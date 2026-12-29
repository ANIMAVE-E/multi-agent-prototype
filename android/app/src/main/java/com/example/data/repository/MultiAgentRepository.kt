package com.example.data.repository

import com.example.data.local.AgentEntity
import com.example.data.local.AppDatabase
import com.example.data.local.AppPreferences
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatThreadEntity
import com.example.data.local.McpServerEntity
import com.example.data.local.ModelEntryEntity
import com.example.data.local.PipelineRunEntity
import com.example.data.local.TelemetryEventEntity
import com.example.data.network.AgentToolDefinition
import com.example.data.network.ChatCompletionResult
import com.example.data.network.EndpointClient
import com.example.data.network.FetchModelsResult
import com.example.data.network.McpTestResult
import com.example.data.network.ParsedMcpImportResult
import com.example.data.network.PingResult
import com.example.data.network.SimpleChatTurn
import com.example.data.network.ToolCallRequest
import com.example.data.pipeline.ModelTier
import com.example.data.pipeline.PipelinePlanner
import com.example.data.pipeline.PipelineRunOutcome
import com.example.data.pipeline.PipelineRunner
import com.example.data.pipeline.PlanValidationResult
import com.example.data.pipeline.SharedContextCache
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

data class SendMessageOutcome(
    val userMessage: ChatMessageEntity,
    val replyMessage: ChatMessageEntity
)

class MultiAgentRepository(
    private val db: AppDatabase,
    private val prefs: AppPreferences,
    val client: EndpointClient = EndpointClient()
) {
    val isDarkTheme: Flow<Boolean> = prefs.isDarkTheme
    val activeThreadId: Flow<String?> = prefs.activeThreadId
    val activeAgentId: Flow<String> = prefs.activeAgentId

    val agents: Flow<List<AgentEntity>> = db.agentDao().observeAll()
    val allModels: Flow<List<ModelEntryEntity>> = db.modelEntryDao().observeAll()
    val threads: Flow<List<ChatThreadEntity>> = db.chatDao().observeThreads()
    val allMessages: Flow<List<ChatMessageEntity>> = db.chatDao().observeAllMessages()
    val telemetry: Flow<List<TelemetryEventEntity>> = db.telemetryDao().observeAll()
    val mcpServers: Flow<List<McpServerEntity>> = db.mcpDao().observeAll()
    val pipelineRuns: Flow<List<PipelineRunEntity>> = db.pipelineRunDao().observeAll()

    val sharedContextCache = SharedContextCache(maxEntries = 64)
    private val chatbotAttemptsCounter = AtomicInteger(0)

    fun observeMessages(threadId: String): Flow<List<ChatMessageEntity>> =
        db.chatDao().observeMessages(threadId)

    fun observeModelsForAgent(agentId: String): Flow<List<ModelEntryEntity>> =
        db.modelEntryDao().observeByAgent(agentId)

    suspend fun ensureSeeded() {
        if (db.agentDao().getAll().isEmpty()) {
            db.agentDao().upsertAll(AppDatabase.defaultAgentSeeds())
        }
    }

    suspend fun setDarkTheme(dark: Boolean) = prefs.setDarkTheme(dark)
    suspend fun setActiveThreadId(id: String?) = prefs.setActiveThreadId(id)
    suspend fun setActiveAgentId(id: String) = prefs.setActiveAgentId(id)

    suspend fun saveAgent(agent: AgentEntity) = db.agentDao().upsert(agent)

    suspend fun addEmployee(name: String, role: String = "Employee"): AgentEntity {
        val current = db.agentDao().getAll()
        val icons = listOf("sparkle", "split")
        val entity = AgentEntity(
            id = "emp-${UUID.randomUUID().toString().take(8)}",
            name = name.trim().ifBlank { "Agent ${current.size}" },
            role = role.trim().ifBlank { "Employee" },
            iconType = icons[current.size % icons.size],
            provider = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            apiKey = "",
            selectedModel = "",
            thinkingEffort = "Medium",
            sortOrder = current.size
        )
        db.agentDao().upsert(entity)
        return entity
    }

    suspend fun deleteAgent(agentId: String): Boolean {
        val existing = db.agentDao().getById(agentId) ?: return false
        if (agentId == "main-agent" || existing.isLeader) return false
        db.agentDao().deleteById(agentId)
        return true
    }

    suspend fun recordErrorMessage(threadId: String, agent: AgentEntity?, message: String) {
        db.chatDao().insertMessage(ChatMessageEntity(
            id = java.util.UUID.randomUUID().toString(), threadId = threadId, senderType = "ERROR",
            agentId = agent?.id, agentLabel = agent?.role ?: "Agent",
            modelId = agent?.selectedModel?.ifBlank { "not configured" } ?: "not configured",
            content = message.ifBlank { "Request timed out or failed." }, createdAt = System.currentTimeMillis()))
    }

    suspend fun createNewThread(targetAgentId: String, initialTitle: String = "New chat"): ChatThreadEntity {
        val now = System.currentTimeMillis()
        val thread = ChatThreadEntity(
            id = UUID.randomUUID().toString(),
            title = initialTitle,
            targetAgentId = targetAgentId,
            createdAt = now,
            updatedAt = now
        )
        db.chatDao().upsertThread(thread)
        prefs.setActiveThreadId(thread.id)
        prefs.setActiveAgentId(targetAgentId)
        return thread
    }

    suspend fun deleteThread(threadId: String) = db.chatDao().deleteThread(threadId)

    suspend fun fetchAndStoreModels(agent: AgentEntity): FetchModelsResult {
        val res = client.fetchModels(agent)
        if (res.models.isNotEmpty()) {
            val existing = db.modelEntryDao().getByAgent(agent.id).associateBy { it.modelId }
            val merged = res.models.map { fresh ->
                val prev = existing[fresh.modelId]
                if (prev != null) {
                    fresh.copy(
                        testStatus = prev.testStatus,
                        latencyMs = prev.latencyMs,
                        errorCode = prev.errorCode,
                        lastTestedAt = prev.lastTestedAt,
                        inPicker = prev.inPicker
                    )
                } else fresh
            }
            db.modelEntryDao().upsertAll(merged)
        }
        db.telemetryDao().insert(
            TelemetryEventEntity(
                agentId = agent.id,
                modelId = agent.selectedModel.ifBlank { "models" },
                callType = "MODEL_LIST",
                success = res.error == null,
                statusCode = res.statusCode,
                latencyMs = res.latencyMs,
                timestamp = System.currentTimeMillis()
            )
        )
        return res
    }

    suspend fun toggleModelInPicker(entry: ModelEntryEntity) {
        db.modelEntryDao().upsert(entry.copy(inPicker = !entry.inPicker))
    }

    suspend fun selectAgentModel(agent: AgentEntity, modelId: String, effort: String? = null) {
        db.agentDao().upsert(agent.copy(selectedModel = modelId, thinkingEffort = effort ?: agent.thinkingEffort))
        val existing = db.modelEntryDao().getByAgent(agent.id).firstOrNull { it.modelId == modelId }
        if (existing != null && !existing.inPicker) db.modelEntryDao().upsert(existing.copy(inPicker = true))
    }


    suspend fun selectModelForAgent(agentId: String, modelId: String) {
        db.agentDao().updateSelectedModel(agentId, modelId)
        val existing = db.modelEntryDao().getByAgent(agentId).firstOrNull { it.modelId == modelId }
        if (existing != null && !existing.inPicker) db.modelEntryDao().setPinned(agentId, modelId, true)
    }

    suspend fun addManualModel(agentId: String, modelId: String, pinInPicker: Boolean = true) {
        val existing = db.modelEntryDao().getByAgent(agentId).firstOrNull { it.modelId == modelId }
        db.modelEntryDao().upsert((existing ?: ModelEntryEntity(agentId = agentId, modelId = modelId, category = "Fast everyday")).copy(inPicker = pinInPicker || (existing?.inPicker ?: false)))
    }

    suspend fun toggleModelPinned(agentId: String, modelId: String, pinned: Boolean) {
        db.modelEntryDao().setPinned(agentId, modelId, pinned)
    }

    suspend fun pingAndRecordAgent(agent: AgentEntity): PingResult {
        val res = client.pingModel(agent, agent.selectedModel)
        val now = System.currentTimeMillis()
        db.agentDao().upsert(
            agent.copy(
                lastPingPassed = res.success,
                lastPingLatencyMs = res.latencyMs,
                lastPingError = res.error,
                lastActiveAt = if (res.success) now else agent.lastActiveAt
            )
        )
        db.telemetryDao().insert(
            TelemetryEventEntity(
                agentId = agent.id,
                modelId = agent.selectedModel.ifBlank { "unset" },
                callType = "PING",
                success = res.success,
                statusCode = res.statusCode,
                latencyMs = res.latencyMs,
                timestamp = now
            )
        )
        if (agent.selectedModel.isNotBlank()) {
            val existing = db.modelEntryDao().getByAgent(agent.id)
                .firstOrNull { it.modelId == agent.selectedModel }
            val entry = (existing ?: ModelEntryEntity(
                agentId = agent.id,
                modelId = agent.selectedModel,
                category = "Fast everyday",
                description = "Manually entered model"
            )).copy(
                testStatus = when {
                    res.success -> "WORKING"
                    res.isTimeout -> "TIMEOUT"
                    else -> "FAILED"
                },
                latencyMs = res.latencyMs,
                errorCode = res.statusCode?.toString() ?: res.error?.take(40),
                lastTestedAt = now
            )
            db.modelEntryDao().upsert(entry)
        }
        return res
    }

    suspend fun pingAndRecordModelEntry(agent: AgentEntity, entry: ModelEntryEntity): PingResult {
        val res = client.pingModel(agent, entry.modelId)
        val now = System.currentTimeMillis()
        db.modelEntryDao().upsert(
            entry.copy(
                testStatus = when {
                    res.success -> "WORKING"
                    res.isTimeout -> "TIMEOUT"
                    else -> "FAILED"
                },
                latencyMs = res.latencyMs,
                errorCode = res.statusCode?.toString() ?: if (res.isTimeout) "TIMEOUT" else res.error?.take(32),
                lastTestedAt = now
            )
        )
        db.telemetryDao().insert(
            TelemetryEventEntity(
                agentId = agent.id,
                modelId = entry.modelId,
                callType = "PING",
                success = res.success,
                statusCode = res.statusCode,
                latencyMs = res.latencyMs,
                timestamp = now
            )
        )
        return res
    }

    suspend fun verifyChatbotLink(agent: AgentEntity, rawUrl: String): PingResult {
        val trimmed = rawUrl.trim()
        val res = client.pingChatbotLink(trimmed)
        db.agentDao().upsert(
            agent.copy(
                chatbotLink = trimmed,
                chatbotVerified = res.success,
                chatbotLastStatus = if (res.success) "ok (${res.latencyMs}ms)" else "failed"
            )
        )
        return res
    }

    fun planPipeline(rawPlanJson: String, availableAgents: List<AgentEntity>): PlanValidationResult {
        val (packs, parseError) = PipelinePlanner.parsePlanJson(rawPlanJson)
        if (parseError != null) {
            return PlanValidationResult(
                valid = false,
                packs = emptyList(),
                errors = listOf(parseError),
                readyCardIds = emptyList(),
                criticalPathIds = emptyList(),
                layers = emptyList()
            )
        }
        return PipelinePlanner.validateAndAnalyze(packs, availableAgents)
    }

    suspend fun runPipeline(
        threadId: String,
        leaderName: String,
        validation: PlanValidationResult,
        availableAgents: List<AgentEntity>,
        allModels: List<ModelEntryEntity>,
        mcpServers: List<McpServerEntity>,
        maxConcurrency: Int = 6,
        cardTimeoutMs: Long = 45_000L,
        tokenBudget: Int = 100_000,
        timeBudgetMs: Long = 180_000L
    ): PipelineRunOutcome {
        val runner = PipelineRunner(
            client = client,
            cache = sharedContextCache,
            maxConcurrency = maxConcurrency,
            cardTimeoutMs = cardTimeoutMs,
            pipelineTimeoutMs = timeBudgetMs,
            tokenBudget = tokenBudget,
            timeBudgetMs = timeBudgetMs,
            chatbotAttemptsCounter = chatbotAttemptsCounter
        )
        val outcome = runner.execute(
            threadId = threadId,
            leaderName = leaderName,
            validation = validation,
            agents = availableAgents,
            allModels = allModels,
            mcpServers = mcpServers
        )
        db.pipelineRunDao().insert(outcome.runEntity)
        outcome.telemetryEvents.forEach { ev ->
            db.telemetryDao().insert(ev)
        }
        return outcome
    }

    internal fun mainAgentTools(): List<AgentToolDefinition> = listOf(
        AgentToolDefinition(
            name = "give_task_to_agent",
            description = "Assign a single task directly to a configured Employee.",
            parametersJson = """{"type":"object","properties":{"employee":{"type":"string"},"task":{"type":"string"},"tier":{"type":"string","enum":["FAST","POWER","SPECIALIST"]},"modelOverride":{"type":"string"},"effortOverride":{"type":"string"}},"required":["employee","task"]}"""
        ),
        AgentToolDefinition(
            name = "plan_pipeline",
            description = "Split work into DAG Contract Packs (owner, dependsOn, area, instruction, example, checklist, outputSchema, tier, allowedTools) and validate dependencies/cycles/critical path.",
            parametersJson = """{"type":"object","properties":{"tasks":{"type":"array","items":{"type":"object"}}},"required":["tasks"]}"""
        ),
        AgentToolDefinition(
            name = "run_pipeline",
            description = "Execute a validated DAG pipeline in parallel with area locks, checker retries, Power escalation, and shared cache.",
            parametersJson = """{"type":"object","properties":{"tasks":{"type":"array","items":{"type":"object"}},"maxConcurrency":{"type":"integer"},"tokenBudget":{"type":"integer"}},"required":[]}"""
        )
    )

    internal fun buildTurnsForRequest(
        activeAgent: AgentEntity,
        configuredEmployees: List<AgentEntity>,
        priorHistory: List<ChatMessageEntity>,
        currentUserMessage: ChatMessageEntity,
        enabledMcpServers: List<McpServerEntity> = emptyList(),
        leaderName: String = "Main Agent"
    ): List<SimpleChatTurn> {
        val turns = mutableListOf<SimpleChatTurn>()

        // Rule-free system turn: strictly Identity + Access information only
        val systemContent = if (activeAgent.isLeader) {
            val identity = "Identity: ${activeAgent.name} (${activeAgent.role}, provider: ${activeAgent.provider}, model: ${activeAgent.selectedModel.ifBlank { "unset" }})."
            val empAccess = if (configuredEmployees.isNotEmpty()) {
                val roster = configuredEmployees.joinToString("; ") { emp ->
                    val extras = buildList {
                        add(emp.role)
                        add("model: ${emp.selectedModel}")
                        add("effort: ${emp.thinkingEffort}")
                        if (emp.persona.isNotBlank()) add("persona: ${emp.persona.take(60)}")
                        if (emp.customContext.isNotBlank()) add("context: ${emp.customContext.take(60)}")
                        if (emp.chatbotLink.isNotBlank()) add("chatbot: configured")
                    }.joinToString(", ")
                    "${emp.name} ($extras)"
                }
                "Access: Configured employees: $roster. Tools: give_task_to_agent, plan_pipeline, run_pipeline, show_output, [[DELEGATE:Exact Employee Name]] message [[/DELEGATE]]."
            } else {
                "Access: Direct endpoint (${activeAgent.provider}); no employees configured. Tools: give_task_to_agent, plan_pipeline, run_pipeline, show_output."
            }
            val mcpAccess = if (enabledMcpServers.isNotEmpty()) {
                val mcpList = enabledMcpServers.joinToString("; ") {
                    "${it.name} (${it.discoveredToolsPreview.ifBlank { it.transport }})"
                }
                " MCP: $mcpList."
            } else ""
            "$identity\n$empAccess$mcpAccess"
        } else {
            buildString {
                append("Identity: ${activeAgent.name} (${activeAgent.role}, provider: ${activeAgent.provider}, model: ${activeAgent.selectedModel.ifBlank { "unset" }}).")
                append("\nAccess: Leader is $leaderName.")
                if (activeAgent.persona.isNotBlank()) append(" Persona: ${activeAgent.persona.trim()}.")
                if (activeAgent.customContext.isNotBlank()) append(" Context: ${activeAgent.customContext.trim()}.")
            }
        }

        if (systemContent.isNotBlank()) {
            turns.add(SimpleChatTurn(role = "system", content = systemContent))
        }

        val validHistoryTurns = priorHistory
            .asSequence()
            .filter { it.id != currentUserMessage.id }
            .mapNotNull { m ->
                when (m.senderType) {
                    "USER" -> {
                        val content = buildString {
                            append(m.content.trim())
                            if (!m.attachmentName.isNullOrBlank()) {
                                if (isNotEmpty()) append("\n")
                                append("[Attached: ${m.attachmentName}]")
                            }
                        }.trim()
                        if (content.isEmpty()) null else SimpleChatTurn("user", content)
                    }
                    "AGENT" -> {
                        val content = m.content.trim()
                        if (content.isEmpty()) null else SimpleChatTurn("assistant", content)
                    }
                    else -> null
                }
            }
            .toList()
            .takeLast(14)

        turns.addAll(validHistoryTurns)

        val currentUserContent = buildString {
            append(currentUserMessage.content.trim())
            if (!currentUserMessage.attachmentName.isNullOrBlank()) {
                if (isNotEmpty()) append("\n")
                append("[Attached: ${currentUserMessage.attachmentName}]")
            }
        }.trim()

        if (currentUserContent.isNotEmpty()) {
            turns.add(SimpleChatTurn(role = "user", content = currentUserContent))
        }
        return turns
    }

    suspend fun sendMessageWithDelegation(
        thread: ChatThreadEntity,
        activeAgent: AgentEntity,
        allAgents: List<AgentEntity>,
        promptText: String,
        attachmentName: String? = null,
        attachmentMimeType: String? = null
    ): SendMessageOutcome {
        val now = System.currentTimeMillis()
        val safePrompt = promptText.trim().ifBlank {
            if (!attachmentName.isNullOrBlank()) "Inspect attached file: $attachmentName" else ""
        }
        val userMsg = ChatMessageEntity(
            id = UUID.randomUUID().toString(),
            threadId = thread.id,
            senderType = "USER",
            agentId = activeAgent.id,
            content = safePrompt,
            attachmentName = attachmentName,
            attachmentMimeType = attachmentMimeType,
            createdAt = now
        )
        val priorMessages = db.chatDao().getMessages(thread.id)
        db.chatDao().insertMessage(userMsg)

        val updatedTitle = if (thread.title == "New chat") {
            safePrompt.take(36).trim().ifBlank { "New chat" }
        } else thread.title
        db.chatDao().upsertThread(thread.copy(title = updatedTitle, updatedAt = now))

        val configuredEmployees = allAgents.filter { !it.isLeader && it.isConfigured }
        val enabledMcp = db.mcpDao().observeAllSnapshot().filter { it.isEnabled }
        val allModelsSnapshot = db.modelEntryDao().getAllSnapshot()
        val leaderName = allAgents.firstOrNull { it.isLeader }?.name ?: "Main Agent"

        val turns = buildTurnsForRequest(
            activeAgent = activeAgent,
            configuredEmployees = configuredEmployees,
            priorHistory = priorMessages,
            currentUserMessage = userMsg,
            enabledMcpServers = enabledMcp,
            leaderName = leaderName
        ).toMutableList()

        val toolsToOffer = if (activeAgent.isLeader) mainAgentTools() else emptyList()

        val primaryRes = client.sendChatCompletion(
            agent = activeAgent,
            turns = turns,
            tools = toolsToOffer
        )
        val callTime = System.currentTimeMillis()
        db.telemetryDao().insert(
            TelemetryEventEntity(
                agentId = activeAgent.id,
                modelId = activeAgent.selectedModel.ifBlank { "unset" },
                callType = "CHAT",
                success = primaryRes.success,
                statusCode = primaryRes.statusCode,
                latencyMs = primaryRes.latencyMs,
                promptTokens = primaryRes.promptTokens,
                completionTokens = primaryRes.completionTokens,
                timestamp = callTime
            )
        )

        if (!primaryRes.success) {
            val errMsg = ChatMessageEntity(
                id = UUID.randomUUID().toString(),
                threadId = thread.id,
                senderType = "ERROR",
                agentId = activeAgent.id,
                agentLabel = activeAgent.role,
                modelId = activeAgent.selectedModel.ifBlank { "not configured" },
                content = primaryRes.error ?: "Request failed. Check Agent Settings.",
                latencyMs = primaryRes.latencyMs,
                createdAt = callTime
            )
            db.chatDao().insertMessage(errMsg)
            return SendMessageOutcome(userMsg, errMsg)
        }

        var currentRes = primaryRes
        var finalContent = primaryRes.content
        var delegationSummary: String? = null
        var diagramJson: String? = null
        var totalPromptTok = primaryRes.promptTokens
        var totalCompletionTok = primaryRes.completionTokens
        var totalLatency = primaryRes.latencyMs

        if (activeAgent.isLeader) {
            var lastValidatedPlan: PlanValidationResult? = null
            var round = 0
            while (round < 6) {
                val nativeTools = currentRes.toolCalls
                val textTool = if (nativeTools.isEmpty()) extractTextToolCall(currentRes.content) else null
                val pendingTools = if (nativeTools.isNotEmpty()) nativeTools else listOfNotNull(textTool)

                if (pendingTools.isEmpty()) {
                    // Check legacy [[DELEGATE:Name]]...[[/DELEGATE]]
                    val delegateRegex = Regex("\\[\\[DELEGATE:([^\\]]+)\\]\\]([\\s\\S]*?)\\[\\[/DELEGATE\\]\\]")
                    val match = delegateRegex.find(currentRes.content)
                    if (match != null) {
                        val targetName = match.groupValues[1].trim()
                        val taskText = match.groupValues[2].trim()
                        val targetEmployee = PipelinePlanner.resolveOwnerAgent(targetName, configuredEmployees)
                        if (targetEmployee != null && taskText.isNotBlank()) {
                            val empOutcome = executeDirectEmployeeTask(
                                employee = targetEmployee,
                                leaderName = activeAgent.name,
                                taskText = taskText,
                                modelOverride = null,
                                effortOverride = null,
                                tier = null,
                                allModels = allModelsSnapshot
                            )
                            totalPromptTok += empOutcome.promptTokens
                            totalCompletionTok += empOutcome.completionTokens
                            totalLatency += empOutcome.latencyMs
                            if (empOutcome.success) {
                                val quoted = empOutcome.content.lines().joinToString("\n") { "> $it" }
                                finalContent = "Here's what **${targetEmployee.name}** (${targetEmployee.provider} · `${empOutcome.effectiveModel}`) replied:\n\n$quoted"
                                delegationSummary = "Delegated to ${targetEmployee.name} · ${empOutcome.latencyMs}ms"
                            } else {
                                finalContent = "Attempted to delegate to **${targetEmployee.name}**, but the request failed: ${empOutcome.error}"
                                delegationSummary = "Delegation failed (${targetEmployee.name})"
                            }
                        }
                    }
                    break
                }

                // Append assistant turn carrying the tool call(s)
                if (nativeTools.isNotEmpty()) {
                    turns.add(
                        SimpleChatTurn(
                            role = "assistant",
                            content = currentRes.content,
                            toolCalls = nativeTools
                        )
                    )
                } else {
                    turns.add(SimpleChatTurn(role = "assistant", content = currentRes.content))
                }

                var lastToolMergedSummary: String? = null
                for (toolReq in pendingTools) {
                    val toolOutput: String = when (toolReq.name.trim().lowercase()) {
                        "give_task_to_agent" -> {
                            val args = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val targetName = args.optString("employee")
                                .ifBlank { args.optString("agent") }
                                .ifBlank { args.optString("owner") }
                                .ifBlank { args.optString("name") }
                            val taskText = args.optString("task")
                                .ifBlank { args.optString("message") }
                                .ifBlank { args.optString("prompt") }
                            val modelOverride = args.optString("modelOverride").trim().ifBlank { null }
                            val effortOverride = args.optString("effortOverride").trim().ifBlank { null }
                            val tier = ModelTier.fromStringOrNull(args.optString("tier"))
                            val targetEmp = PipelinePlanner.resolveOwnerAgent(targetName, configuredEmployees)

                            if (targetEmp == null) {
                                JSONObject().put("success", false).put("error", "Employee '$targetName' not found or not configured.").toString()
                            } else if (taskText.isBlank()) {
                                JSONObject().put("success", false).put("error", "Task description is blank.").toString()
                            } else {
                                val empOutcome = executeDirectEmployeeTask(
                                    employee = targetEmp,
                                    leaderName = activeAgent.name,
                                    taskText = taskText,
                                    modelOverride = modelOverride,
                                    effortOverride = effortOverride,
                                    tier = tier,
                                    allModels = allModelsSnapshot
                                )
                                totalPromptTok += empOutcome.promptTokens
                                totalCompletionTok += empOutcome.completionTokens
                                totalLatency += empOutcome.latencyMs
                                if (empOutcome.success) {
                                    delegationSummary = "Delegated to ${targetEmp.name} · ${empOutcome.latencyMs}ms"
                                    JSONObject()
                                        .put("success", true)
                                        .put("employee", targetEmp.name)
                                        .put("model", empOutcome.effectiveModel)
                                        .put("viaChatbot", empOutcome.viaChatbot)
                                        .put("selfRetried", empOutcome.retryCount > 0)
                                        .put("output", empOutcome.content)
                                        .toString()
                                } else {
                                    delegationSummary = "Delegation failed (${targetEmp.name})"
                                    JSONObject()
                                        .put("success", false)
                                        .put("employee", targetEmp.name)
                                        .put("error", empOutcome.error ?: "Failed")
                                        .toString()
                                }
                            }
                        }

                        "show_output" -> {
                            val argsObj = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            diagramJson = JSONObject()
                                .put("kind", argsObj.optString("kind", "diagram"))
                                .put("title", argsObj.optString("title"))
                                .put("content", argsObj.optString("content"))
                                .put("url", argsObj.optString("url"))
                                .toString()
                            JSONObject().put("success", true).put("shown", argsObj.optString("kind", "diagram")).toString()
                        }

                        "plan_pipeline" -> {
                            val plan = planPipeline(toolReq.argumentsJson, allAgents)
                            if (plan.valid) lastValidatedPlan = plan
                            PipelinePlanner.toPlanResponseJson(plan)
                        }

                        "run_pipeline" -> {
                            val argsObj = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val hasExplicitTasks = argsObj.has("tasks") || argsObj.has("cards") || argsObj.has("packs")
                            val planToRun = if (hasExplicitTasks || lastValidatedPlan == null) {
                                planPipeline(toolReq.argumentsJson, allAgents)
                            } else {
                                lastValidatedPlan
                            }
                            if (!planToRun.valid) {
                                PipelinePlanner.toPlanResponseJson(planToRun)
                            } else {
                                val reqConcurrency = argsObj.optInt("maxConcurrency", 6)
                                val reqTokenBudget = argsObj.optInt("tokenBudget", 100_000).coerceAtLeast(1000)
                                val outcome = runPipeline(
                                    threadId = thread.id,
                                    leaderName = activeAgent.name,
                                    validation = planToRun,
                                    availableAgents = allAgents,
                                    allModels = allModelsSnapshot,
                                    mcpServers = enabledMcp,
                                    maxConcurrency = reqConcurrency,
                                    tokenBudget = reqTokenBudget
                                )
                                totalPromptTok += outcome.summary.totalTokens
                                totalLatency += outcome.summary.durationMs
                                diagramJson = outcome.summary.diagramJson
                                delegationSummary = "Pipeline: ${outcome.summary.completedCards}/${outcome.summary.totalCards} cards · peak ${outcome.summary.parallelPeak}x · ${outcome.summary.durationMs}ms"
                                lastToolMergedSummary = outcome.summary.mergedContent
                                outcome.summary.mergedContent
                            }
                        }

                        else -> JSONObject().put("error", "Unknown tool '${toolReq.name}'").toString()
                    }

                    if (nativeTools.isNotEmpty()) {
                        turns.add(
                            SimpleChatTurn(
                                role = "tool",
                                content = toolOutput,
                                toolCallId = toolReq.id,
                                toolName = toolReq.name
                            )
                        )
                    } else {
                        turns.add(SimpleChatTurn(role = "user", content = "Tool '${toolReq.name}' output:\n$toolOutput"))
                    }
                }

                val nextRes = client.sendChatCompletion(
                    agent = activeAgent,
                    turns = turns,
                    tools = toolsToOffer
                )
                val stepTime = System.currentTimeMillis()
                db.telemetryDao().insert(
                    TelemetryEventEntity(
                        agentId = activeAgent.id,
                        modelId = activeAgent.selectedModel.ifBlank { "unset" },
                        callType = "CHAT",
                        success = nextRes.success,
                        statusCode = nextRes.statusCode,
                        latencyMs = nextRes.latencyMs,
                        promptTokens = nextRes.promptTokens,
                        completionTokens = nextRes.completionTokens,
                        timestamp = stepTime
                    )
                )
                totalPromptTok += nextRes.promptTokens
                totalCompletionTok += nextRes.completionTokens
                totalLatency += nextRes.latencyMs

                if (!nextRes.success) {
                    if (lastToolMergedSummary != null) {
                        finalContent = "$lastToolMergedSummary\n\n*(Main synthesis error: ${nextRes.error})*"
                    } else {
                        finalContent = nextRes.error ?: "Main Agent follow-up failed."
                    }
                    break
                }

                currentRes = nextRes
                finalContent = nextRes.content.ifBlank { lastToolMergedSummary.orEmpty() }
                round++
            }
        }

        db.agentDao().upsert(
            activeAgent.copy(
                lastActiveAt = callTime,
                lastPingPassed = true,
                lastPingLatencyMs = primaryRes.latencyMs
            )
        )

        val replyMsg = ChatMessageEntity(
            id = UUID.randomUUID().toString(),
            threadId = thread.id,
            senderType = "AGENT",
            agentId = activeAgent.id,
            agentLabel = if (activeAgent.isLeader) "Leader" else activeAgent.name,
            modelId = activeAgent.selectedModel,
            content = finalContent.ifBlank { "(Empty response returned by endpoint)" },
            delegationSummary = delegationSummary,
            diagramJson = diagramJson,
            promptTokens = totalPromptTok,
            completionTokens = totalCompletionTok,
            latencyMs = totalLatency,
            createdAt = System.currentTimeMillis()
        )
        db.chatDao().insertMessage(replyMsg)
        db.chatDao().upsertThread(thread.copy(title = updatedTitle, updatedAt = replyMsg.createdAt))
        return SendMessageOutcome(userMsg, replyMsg)
    }

    private data class DirectEmployeeOutcome(
        val success: Boolean,
        val content: String = "",
        val error: String? = null,
        val effectiveModel: String = "",
        val viaChatbot: Boolean = false,
        val retryCount: Int = 0,
        val promptTokens: Int = 0,
        val completionTokens: Int = 0,
        val latencyMs: Long = 0L
    )

    private suspend fun executeDirectEmployeeTask(
        employee: AgentEntity,
        leaderName: String,
        taskText: String,
        modelOverride: String?,
        effortOverride: String?,
        tier: ModelTier?,
        allModels: List<ModelEntryEntity>
    ): DirectEmployeeOutcome {
        val runner = PipelineRunner(
            client = client,
            cache = sharedContextCache,
            chatbotAttemptsCounter = chatbotAttemptsCounter
        )
        val resolved = runner.resolveEphemeralAgent(
            baseAgent = employee,
            requestedTier = tier,
            modelOverride = modelOverride,
            effortOverride = effortOverride,
            agentModels = allModels.filter { it.agentId == employee.id }
        ).agent

        val useChatbot = resolved.chatbotLink.isNotBlank() &&
            (chatbotAttemptsCounter.getAndIncrement() % 10 != 9)

        val sysPrompt = buildString {
            append("Identity: ${resolved.name} (${resolved.role}, model: ${resolved.selectedModel}, effort: ${resolved.thinkingEffort}).\n")
            append("Leader: $leaderName assigned this task. Deliver a complete result for $leaderName.")
            if (resolved.persona.isNotBlank()) append("\nPersona: ${resolved.persona.trim()}")
            if (resolved.customContext.isNotBlank()) append("\nContext: ${resolved.customContext.trim()}")
        }

        suspend fun invoke(turns: List<SimpleChatTurn>): ChatCompletionResult {
            return if (useChatbot) {
                client.callChatbotBridge(
                    chatbotUrl = resolved.chatbotLink,
                    payloadJson = JSONObject()
                        .put("leader", leaderName)
                        .put("employee", resolved.name)
                        .put("role", resolved.role)
                        .put("persona", resolved.persona)
                        .put("context", resolved.customContext)
                        .put("model", resolved.selectedModel)
                        .put("effort", resolved.thinkingEffort)
                        .put("task", turns.lastOrNull { it.role == "user" }?.content.orEmpty())
                )
            } else {
                client.sendChatCompletion(resolved, turns)
            }
        }

        val initialRes = invoke(
            listOf(
                SimpleChatTurn("system", sysPrompt),
                SimpleChatTurn("user", taskText)
            )
        )

        var totalPrompt = initialRes.promptTokens
        var totalCompletion = initialRes.completionTokens
        var totalLatency = initialRes.latencyMs
        var selfRetryCount = 0
        var finalRes = initialRes

        // Employee decides self-fix if draft succeeds (HTTP 200) yet has obvious incomplete/placeholder markers; NEVER retries provider errors
        if (initialRes.success && (initialRes.content.isBlank() || Regex("\\b(TODO|TBD|PLACEHOLDER)\\b", RegexOption.IGNORE_CASE).containsMatchIn(initialRes.content))) {
            selfRetryCount = 1
            val fixRes = invoke(
                listOf(
                    SimpleChatTurn("system", sysPrompt),
                    SimpleChatTurn("user", "$taskText\n\nSelf-check found blank/TODO content in draft:\n${initialRes.content}\n\nFix and finalize the response for $leaderName.")
                )
            )
            totalPrompt += fixRes.promptTokens
            totalCompletion += fixRes.completionTokens
            totalLatency += fixRes.latencyMs
            if (fixRes.success) {
                finalRes = fixRes
            } else {
                // Surface provider error clearly
                val empTime = System.currentTimeMillis()
                db.telemetryDao().insert(
                    TelemetryEventEntity(
                        agentId = employee.id,
                        modelId = resolved.selectedModel,
                        callType = "DELEGATION",
                        success = false,
                        statusCode = fixRes.statusCode,
                        latencyMs = totalLatency,
                        promptTokens = totalPrompt,
                        completionTokens = totalCompletion,
                        wasDelegated = true,
                        viaChatbot = useChatbot,
                        retryCount = selfRetryCount,
                        tierUsed = tier?.name.orEmpty(),
                        timestamp = empTime
                    )
                )
                return DirectEmployeeOutcome(
                    success = false,
                    error = fixRes.error,
                    effectiveModel = resolved.selectedModel,
                    viaChatbot = useChatbot,
                    retryCount = selfRetryCount,
                    promptTokens = totalPrompt,
                    completionTokens = totalCompletion,
                    latencyMs = totalLatency
                )
            }
        }

        val empTime = System.currentTimeMillis()
        db.telemetryDao().insert(
            TelemetryEventEntity(
                agentId = employee.id,
                modelId = resolved.selectedModel,
                callType = "DELEGATION",
                success = finalRes.success,
                statusCode = finalRes.statusCode,
                latencyMs = totalLatency,
                promptTokens = totalPrompt,
                completionTokens = totalCompletion,
                wasDelegated = true,
                viaChatbot = useChatbot,
                retryCount = selfRetryCount,
                tierUsed = tier?.name.orEmpty(),
                timestamp = empTime
            )
        )
        if (finalRes.success) {
            db.agentDao().upsert(
                employee.copy(
                    lastActiveAt = empTime,
                    lastPingPassed = true,
                    lastPingLatencyMs = totalLatency
                )
            )
        }
        return DirectEmployeeOutcome(
            success = finalRes.success,
            content = finalRes.content,
            error = finalRes.error,
            effectiveModel = resolved.selectedModel,
            viaChatbot = useChatbot,
            retryCount = selfRetryCount,
            promptTokens = totalPrompt,
            completionTokens = totalCompletion,
            latencyMs = totalLatency
        )
    }

    private fun extractTextToolCall(content: String): ToolCallRequest? {
        val toolRegex = Regex("\\[\\[TOOL:([a-zA-Z0-9_]+)\\]\\]([\\s\\S]*?)\\[\\[/TOOL\\]\\]")
        val match = toolRegex.find(content) ?: return null
        val name = match.groupValues[1].trim()
        val args = match.groupValues[2].trim().ifBlank { "{}" }
        return ToolCallRequest(
            id = "text_tool_${UUID.randomUUID().toString().take(8)}",
            name = name,
            argumentsJson = args
        )
    }

    suspend fun saveMcpServer(server: McpServerEntity) = db.mcpDao().upsert(server)
    suspend fun saveMcpServers(servers: List<McpServerEntity>) = db.mcpDao().upsertAll(servers)
    suspend fun deleteMcpServer(id: String) = db.mcpDao().deleteById(id)

    fun parseMcpJson(raw: String): ParsedMcpImportResult = client.parseMcpServersJson(raw)

    suspend fun testAndRecordMcpServer(server: McpServerEntity): McpTestResult {
        val res = client.testMcpServer(server)
        db.mcpDao().upsert(
            server.copy(
                connectionStatus = if (res.success) "CONNECTED" else "FAILED",
                discoveredToolsCount = res.toolsCount,
                discoveredToolsPreview = res.toolsPreview,
                lastError = res.error,
                lastCheckedAt = System.currentTimeMillis()
            )
        )
        return res
    }

    suspend fun clearAllSavedData() {
        db.modelEntryDao().clearAll()
        db.chatDao().clearMessages()
        db.chatDao().clearThreads()
        db.telemetryDao().clearAll()
        db.mcpDao().clearAll()
        db.pipelineRunDao().clearAll()
        sharedContextCache.clear()
        db.agentDao().clearAll()
        db.agentDao().upsertAll(AppDatabase.defaultAgentSeeds())
        prefs.clearSelections()
    }
}
