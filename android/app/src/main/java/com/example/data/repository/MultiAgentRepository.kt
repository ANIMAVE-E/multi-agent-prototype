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
    val pendingAppAction = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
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


    suspend fun selectEffortForAgent(agentId: String, effort: String) {
        db.agentDao().updateThinkingEffort(agentId, effort)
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
        AgentToolDefinition("create_employee","Create a new Employee agent in this app. Use when user asks to create/add an employee. Defaults inherit Leader provider/model/key if not given.", """{"type":"object","properties":{"name":{"type":"string"},"role":{"type":"string"},"persona":{"type":"string"},"context":{"type":"string"},"provider":{"type":"string"},"baseUrl":{"type":"string"},"model":{"type":"string"},"effort":{"type":"string","enum":["Low","Medium","High","Max"]},"chatbotLink":{"type":"string"}},"required":["name"]}"""),
        AgentToolDefinition("update_employee","Update an existing Employee (name/persona/context/provider/model/effort/chatbotLink).", """{"type":"object","properties":{"employee":{"type":"string"},"name":{"type":"string"},"role":{"type":"string"},"persona":{"type":"string"},"context":{"type":"string"},"provider":{"type":"string"},"baseUrl":{"type":"string"},"model":{"type":"string"},"effort":{"type":"string"},"chatbotLink":{"type":"string"}},"required":["employee"]}"""),
        AgentToolDefinition("delete_employee","Delete an Employee by name. Leader cannot be deleted.", """{"type":"object","properties":{"employee":{"type":"string"}},"required":["employee"]}"""),
        AgentToolDefinition("give_task_to_agent","Assign a single task directly to a configured Employee.", """{"type":"object","properties":{"employee":{"type":"string"},"task":{"type":"string"},"tier":{"type":"string","enum":["FAST","POWER","SPECIALIST"]},"modelOverride":{"type":"string"},"effortOverride":{"type":"string"}},"required":["employee","task"]}"""),
        AgentToolDefinition("plan_pipeline","Split work into DAG Contract Packs and validate dependencies/cycles/critical path.", """{"type":"object","properties":{"tasks":{"type":"array","items":{"type":"object","properties":{"id":{"type":"string"},"owner":{"type":"string"},"instruction":{"type":"string"}}}}},"required":["tasks"]}"""),
        AgentToolDefinition("run_pipeline","Execute a validated DAG pipeline in parallel with locks, checker retries, cache.", """{"type":"object","properties":{"tasks":{"type":"array","items":{"type":"object","properties":{"id":{"type":"string"},"owner":{"type":"string"},"instruction":{"type":"string"}}}},"maxConcurrency":{"type":"integer"},"tokenBudget":{"type":"integer"}},"required":[]}"""),
        AgentToolDefinition("site_access","Read full app access information: agents (keys masked), models, MCP servers, threads.", """{"type":"object","properties":{},"required":[]}"""),
        AgentToolDefinition("show_output","Show output in the universal in-chat window: diagram/chart/table/code/html/react/image/video. For kind=diagram, content is node/edge lines (see draw_diagram); arrow-chain/mermaid text in chat does not render, this tool does. For a web page/website/landing page/UI page request, call this with kind=html and content = one complete self-contained HTML file (inline CSS+JS) in the same turn; that renders a real live preview card with Preview/Code toggle. kind=react with a full component also renders. Code dumped in chat text or describing a page does not create a page. The window is only a viewpoint: output can be any size, user pans/zooms 10-1000%, nothing is fitted or cut.", """{"type":"object","properties":{"kind":{"type":"string"},"title":{"type":"string"},"content":{"type":"string"},"url":{"type":"string"}},"required":["kind","content"]}"""),
        AgentToolDefinition("draw_diagram","Draw a diagram in the in-chat diagram window. Content format: one node/edge per line, e.g. A[Title|detail line] -->|wire label| B{Decision?} and B --> C[Next|detail]. Rich cards with title+detail, labelled wires, diamond for decisions. The window is only a viewpoint, never a limit: draw freely at full scale, however big, any direction; user pans/zooms 10-1000%. Use whenever user asks draw/make/show diagram/flowchart/architecture, including misspellings like 'dia gram'. Mermaid, ASCII or arrow-chain text (A \u2192 B \u2192 C) in chat does not render; never claim rendered in output window without calling this tool.", """{"type":"object","properties":{"title":{"type":"string"},"content":{"type":"string"}},"required":["content"]}"""),
        AgentToolDefinition("draw_chart","Draw a chart in the in-chat output window. Content: label:value lines.", """{"type":"object","properties":{"title":{"type":"string"},"content":{"type":"string"}},"required":["content"]}"""),
        AgentToolDefinition("app_action","Control the app itself: delete_chat (current or threadId), new_chat, clear_chat, clear_diagram, clear_chart, clear_output (remove diagram/chart/output window card from this chat, text stays), open_section (chat/employees/monitor/mcp/guide), open_settings (employee name or main), set_own_model, set_own_effort.", """{"type":"object","properties":{"action":{"type":"string","enum":["delete_chat","new_chat","clear_chat","clear_diagram","clear_chart","clear_output","open_section","open_settings","set_own_model","set_own_effort"]},"threadId":{"type":"string"},"section":{"type":"string"},"employee":{"type":"string"},"model":{"type":"string"},"effort":{"type":"string"}},"required":["action"]}"""),
        AgentToolDefinition("mcp_call","Call a tool on a connected MCP server.", """{"type":"object","properties":{"server":{"type":"string"},"tool":{"type":"string"},"arguments":{"type":"object","properties":{}}},"required":["server","tool"]}""")
    )

    /** Employees get the same output tools as Main (draw/show), not Leader-only tools. */
    internal fun employeeTools(): List<AgentToolDefinition> =
        mainAgentTools().filter { it.name in setOf("draw_diagram", "show_output", "draw_chart", "mcp_call", "app_action") }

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
                "Access: Configured employees: $roster. Tools available to you in this session: create_employee, update_employee, delete_employee, give_task_to_agent, plan_pipeline, run_pipeline, site_access, show_output, draw_diagram, draw_chart, mcp_call, app_action. You can create employees yourself with create_employee."
            } else {
                "Access: Direct endpoint (${activeAgent.provider}); no employees configured. Tools available to you in this session: create_employee, update_employee, delete_employee, give_task_to_agent, plan_pipeline, run_pipeline, site_access, show_output, draw_diagram, draw_chart, mcp_call, app_action. You can create employees yourself with create_employee."
            }
            val mcpAccess = if (enabledMcpServers.isNotEmpty()) {
                val mcpList = enabledMcpServers.joinToString("; ") {
                    "${it.name} (${it.discoveredToolsPreview.ifBlank { it.transport }})"
                }
                " MCP: $mcpList."
            } else ""
            "$identity\n$empAccess$mcpAccess\nOutput information: diagrams/charts/tables/code are shown in the in-chat output window via draw_diagram/draw_chart/show_output. When the user asks to draw/make/show a diagram, flowchart or architecture map - including misspellings like 'dia gram', 'diagramm' or 'digram' - draw_diagram with node/edge content renders the diagram window. Mermaid, ASCII or arrow-chain text (A \u2192 B \u2192 C) in chat does not render as a diagram, and saying 'rendered in the output window' without calling the tool shows nothing. The window is only a viewpoint - draw freely at full scale, any size, user pans/zooms 10-1000%.\nWeb page function: when the user asks to create/make/build a web page, website, landing page, React page or UI page, show_output with kind=html and content as one complete self-contained HTML file (inline CSS and JS), or kind=react with the full component, renders the real page in a preview card with Preview/Code icon toggle. Code text in chat alone renders as a code card. Page design is independent of this app: its colours, layout and style belong to the page topic, separate from the app interface.\nWork information: For very big work, work is usually done by splitting it into parts, giving parts to employees in parallel where independent, checking each part, and merging into one final result. Small work is usually done directly. This is information about how work is done here."
        } else {
            buildString {
                append("Identity: ${activeAgent.name} (${activeAgent.role}, provider: ${activeAgent.provider}, model: ${activeAgent.selectedModel.ifBlank { "unset" }}).")
                append("\nAccess: Leader is $leaderName.")
                if (activeAgent.persona.isNotBlank()) append(" Persona: ${activeAgent.persona.trim()}.")
                if (activeAgent.customContext.isNotBlank()) append(" Context: ${activeAgent.customContext.trim()}.")
                append("\nOutput information: diagrams/charts/tables/code are shown in the in-chat output window via draw_diagram/draw_chart/show_output. When the user asks to draw/make/show a diagram, flowchart or architecture map - including misspellings like 'dia gram', 'diagramm' or 'digram' - draw_diagram with node/edge content renders the diagram window. Mermaid, ASCII or arrow-chain text (A \u2192 B \u2192 C) in chat does not render as a diagram, and saying 'rendered in the output window' without calling the tool shows nothing. The window is only a viewpoint - draw freely at full scale, any size, user pans/zooms 10-1000%.\nWeb page function: when the user asks to create/make/build a web page, website, landing page, React page or UI page, show_output with kind=html and content as one complete self-contained HTML file (inline CSS and JS), or kind=react with the full component, renders the real page in a preview card with Preview/Code icon toggle. Code text in chat alone renders as a code card. Page design is independent of this app: its colours, layout and style belong to the page topic, separate from the app interface.")
                append("\nTools available to you in this session: draw_diagram, show_output, draw_chart, mcp_call, app_action (clear_diagram/clear_chart/clear_output removes the diagram/chart/output window from this chat).")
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

        val toolsToOffer = if (activeAgent.isLeader) mainAgentTools() else employeeTools()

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
        var replyThreadId: String = thread.id
        var diagramJson: String? = null
        var totalPromptTok = primaryRes.promptTokens
        var totalCompletionTok = primaryRes.completionTokens
        var totalLatency = primaryRes.latencyMs

        run {
            var lastValidatedPlan: PlanValidationResult? = null
            var round = 0
            while (round < 6) {
                val nativeTools = currentRes.toolCalls
                val textTool = if (nativeTools.isEmpty()) extractTextToolCall(currentRes.content) else null
                val pendingTools = if (nativeTools.isNotEmpty()) nativeTools else listOfNotNull(textTool)

                if (pendingTools.isEmpty()) {
                    // Check legacy [[DELEGATE:Name]]...[[/DELEGATE]]
                    val delegateRegex = Regex("\\[\\[DELEGATE:([^\\]]+)\\]\\]([\\s\\S]*?)\\[\\[/DELEGATE\\]\\]")
                    val match = if (activeAgent.isLeader) delegateRegex.find(currentRes.content) else null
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
                    val toolOutput: String = if (!activeAgent.isLeader &&
                        toolReq.name.trim().lowercase() !in setOf("draw_diagram", "show_output", "draw_chart", "mcp_call", "app_action")
                    ) {
                        JSONObject().put("error", "Tool '${toolReq.name}' is not available to Employees").toString()
                    } else when (toolReq.name.trim().lowercase()) {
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
                                    if (diagramJson.isNullOrBlank() && MermaidDiagram.containsMermaid(empOutcome.content)) {
                                        MermaidDiagram.parseReply(empOutcome.content)?.let { parsed ->
                                            diagramJson = MermaidDiagram.toDiagramJson(parsed)
                                        }
                                    }
                                    if (diagramJson.isNullOrBlank()) {
                                        webpageJsonFromReply(empOutcome.content)?.let { diagramJson = it }
                                    }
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
                            diagramJson = if (argsObj.optString("kind", "diagram") == "diagram") {
                                MermaidDiagram.diagramJsonFromToolContent(argsObj.optString("content"), argsObj.optString("title"))
                                    ?: JSONObject().put("kind", "diagram").put("title", argsObj.optString("title")).put("content", argsObj.optString("content")).put("url", argsObj.optString("url")).toString()
                            } else {
                                JSONObject()
                                    .put("kind", argsObj.optString("kind", "diagram"))
                                    .put("title", argsObj.optString("title"))
                                    .put("content", argsObj.optString("content"))
                                    .put("url", argsObj.optString("url"))
                                    .toString()
                            }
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

                        "create_employee" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val allNow = db.agentDao().getAll()
                            val empName = a.optString("name").trim().ifBlank { "Employee ${allNow.count { !it.isLeader } + 1}" }
                            val provider = a.optString("provider").trim().ifBlank { activeAgent.provider }
                            val preset = com.example.data.network.ProviderPresets.findByName(provider)
                            val sameProvider = provider.equals(activeAgent.provider, true)
                            val entity = AgentEntity(
                                id = "emp-${UUID.randomUUID().toString().take(8)}",
                                name = empName, role = a.optString("role").trim().ifBlank { "Employee" },
                                iconType = if (allNow.size % 2 == 0) "sparkle" else "split",
                                provider = preset?.name ?: provider,
                                baseUrl = a.optString("baseUrl").trim().ifBlank { if (sameProvider) activeAgent.baseUrl else (preset?.defaultBaseUrl ?: "") },
                                apiKey = if (sameProvider) activeAgent.apiKey else "",
                                selectedModel = a.optString("model").trim().ifBlank { if (sameProvider) activeAgent.selectedModel else "" },
                                thinkingEffort = a.optString("effort").trim().ifBlank { "Low" },
                                persona = a.optString("persona"), customContext = a.optString("context"),
                                chatbotLink = a.optString("chatbotLink"), sortOrder = allNow.size
                            )
                            db.agentDao().upsert(entity)
                            if (entity.selectedModel.isNotBlank()) runCatching { addManualModel(entity.id, entity.selectedModel, true) }
                            delegationSummary = "Created employee ${entity.name}"
                            JSONObject().put("success", true).put("created", entity.name).put("provider", entity.provider).put("model", entity.selectedModel).put("configured", entity.isConfigured).toString()
                        }
                        "update_employee" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val target = PipelinePlanner.resolveOwnerAgent(a.optString("employee"), db.agentDao().getAll().filter { !it.isLeader })
                            if (target == null) JSONObject().put("success", false).put("error", "Employee not found").toString()
                            else {
                                val upd = target.copy(
                                    name = a.optString("name").trim().ifBlank { target.name }, role = a.optString("role").trim().ifBlank { target.role },
                                    persona = if (a.has("persona")) a.optString("persona") else target.persona,
                                    customContext = if (a.has("context")) a.optString("context") else target.customContext,
                                    provider = a.optString("provider").trim().ifBlank { target.provider },
                                    baseUrl = a.optString("baseUrl").trim().ifBlank { target.baseUrl },
                                    selectedModel = a.optString("model").trim().ifBlank { target.selectedModel },
                                    thinkingEffort = a.optString("effort").trim().ifBlank { target.thinkingEffort },
                                    chatbotLink = if (a.has("chatbotLink")) a.optString("chatbotLink") else target.chatbotLink
                                )
                                db.agentDao().upsert(upd)
                                JSONObject().put("success", true).put("updated", upd.name).toString()
                            }
                        }
                        "delete_employee" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val target = PipelinePlanner.resolveOwnerAgent(a.optString("employee"), db.agentDao().getAll().filter { !it.isLeader })
                            if (target == null) JSONObject().put("success", false).put("error", "Employee not found").toString()
                            else JSONObject().put("success", deleteAgent(target.id)).put("deleted", target.name).toString()
                        }
                        "site_access" -> {
                            val agentsNow = db.agentDao().getAll()
                            val arr = org.json.JSONArray()
                            agentsNow.forEach { ag -> arr.put(JSONObject().put("name", ag.name).put("role", ag.role).put("provider", ag.provider).put("model", ag.selectedModel).put("effort", ag.thinkingEffort).put("configured", ag.isConfigured).put("apiKey", if (ag.apiKey.isBlank()) "not set" else "set (masked)")) }
                            JSONObject().put("agents", arr).put("mcpServers", org.json.JSONArray(enabledMcp.map { it.name })).put("threads", org.json.JSONArray(db.chatDao().observeThreadsSnapshot().map { JSONObject().put("id", it.id).put("title", it.title) })).put("currentThreadId", thread.id).put("tools", org.json.JSONArray(mainAgentTools().map { it.name })).toString()
                        }
                        "draw_diagram", "draw_chart" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val kind = if (toolReq.name == "draw_chart") "chart" else "diagram"
                            diagramJson = if (kind == "diagram") {
                                MermaidDiagram.diagramJsonFromToolContent(a.optString("content"), a.optString("title"))
                                    ?: JSONObject().put("kind", kind).put("title", a.optString("title")).put("content", a.optString("content")).put("url", "").toString()
                            } else {
                                JSONObject().put("kind", kind).put("title", a.optString("title")).put("content", a.optString("content")).put("url", "").toString()
                            }
                            JSONObject().put("success", true).put("shown", kind).toString()
                        }
                        "mcp_call" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val server = enabledMcp.firstOrNull { it.name.equals(a.optString("server"), true) } ?: enabledMcp.firstOrNull()
                            if (server == null) JSONObject().put("success", false).put("error", "No MCP server connected").toString()
                            else client.callMcpTool(server, a.optString("tool"), a.optJSONObject("arguments") ?: JSONObject())
                        }
                        "app_action" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val act = a.optString("action")
                            if (!activeAgent.isLeader && act !in setOf(
                                    "clear_diagram", "clear_chart", "clear_output",
                                    "open_section", "set_own_model", "set_own_effort"
                                )
                            ) {
                                JSONObject().put("success", false)
                                    .put("error", "app_action '$act' is Leader-only").toString()
                            } else when (act) {
                                "clear_diagram", "clear_chart", "clear_output" -> {
                                    val tid = a.optString("threadId").trim().ifBlank { thread.id }
                                    val pattern = when (act) {
                                        "clear_diagram" -> "%\"kind\":\"diagram\"%"
                                        "clear_chart" -> "%\"kind\":\"chart\"%"
                                        else -> "%"
                                    }
                                    val cleared = db.chatDao().clearOutputJson(tid, pattern)
                                    if (tid == thread.id) diagramJson = null
                                    JSONObject().put("success", true).put("cleared", act)
                                        .put("cardsRemoved", cleared).toString()
                                }
                                "delete_chat" -> {
                                    val tid = a.optString("threadId").trim().ifBlank { thread.id }
                                    db.chatDao().deleteThread(tid)
                                    if (tid == thread.id) { prefs.setActiveThreadId(null); replyThreadId = "" }
                                    JSONObject().put("success", true).put("deletedChat", tid).toString()
                                }
                                "new_chat" -> {
                                    val t = createNewThread(activeAgent.id)
                                    pendingAppAction.value = "open_section:chat"
                                    JSONObject().put("success", true).put("newChat", t.id).toString()
                                }
                                "clear_chat" -> {
                                    db.chatDao().deleteThread(thread.id)
                                    val t = createNewThread(activeAgent.id); replyThreadId = t.id
                                    JSONObject().put("success", true).put("clearedChat", thread.id).put("newChat", t.id).toString()
                                }
                                "open_section" -> { pendingAppAction.value = "open_section:" + a.optString("section").trim().lowercase(); JSONObject().put("success", true).toString() }
                                "open_settings" -> {
                                    val target = PipelinePlanner.resolveOwnerAgent(a.optString("employee"), db.agentDao().getAll()) ?: activeAgent
                                    pendingAppAction.value = "open_settings:" + target.id
                                    JSONObject().put("success", true).put("settingsFor", target.name).toString()
                                }
                                "set_own_model" -> {
                                    val m = a.optString("model").trim()
                                    if (m.isBlank()) JSONObject().put("success", false).put("error", "model blank").toString()
                                    else { db.agentDao().upsert(activeAgent.copy(selectedModel = m)); runCatching { addManualModel(activeAgent.id, m, true) }; JSONObject().put("success", true).put("model", m).toString() }
                                }
                                "set_own_effort" -> {
                                    val e = a.optString("effort").trim().replaceFirstChar { it.uppercase() }
                                    db.agentDao().upsert(activeAgent.copy(thinkingEffort = e.ifBlank { "Low" }))
                                    JSONObject().put("success", true).put("effort", e).toString()
                                }
                                else -> JSONObject().put("success", false).put("error", "Unknown app_action").toString()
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

        // Hard fallback: raw mermaid/ASCII/arrow-chain diagram text -> diagram window card,
        // raw dump stripped from visible text. Applies to Leader and Employees.
        if (diagramJson.isNullOrBlank()) {
            webpageJsonFromReply(finalContent)?.let { diagramJson = it }
        }
        if (diagramJson.isNullOrBlank() && MermaidDiagram.containsMermaid(finalContent)) {
            MermaidDiagram.parseReply(finalContent)?.let { parsed ->
                diagramJson = MermaidDiagram.toDiagramJson(parsed)
                if (parsed.cleanedText.isNotBlank()) finalContent = parsed.cleanedText
            }
        }

        val replyMsg = ChatMessageEntity(
            id = UUID.randomUUID().toString(),
            threadId = replyThreadId.ifBlank { thread.id },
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
        if (replyThreadId.isNotBlank()) {
            db.chatDao().insertMessage(replyMsg)
            if (replyThreadId == thread.id) db.chatDao().upsertThread(thread.copy(title = updatedTitle, updatedAt = replyMsg.createdAt))
        }
        return SendMessageOutcome(userMsg, replyMsg)
    }

    /** If a reply contains web page code (fenced html/jsx or raw HTML/React)
     * but no show_output call was made, build the output-card JSON so the
     * page still renders as a Preview/Code card. */
    internal fun webpageJsonFromReply(content: String): String? {
        val fence = Regex("(?s)```(html|htm|jsx|tsx|react)[ \\t]*\\n?(.*?)(?:```|\\z)", RegexOption.IGNORE_CASE)
            .find(content)
        val kind: String
        val code: String
        if (fence != null && fence.groupValues[2].isNotBlank()) {
            kind = if (fence.groupValues[1].lowercase() in setOf("html", "htm")) "html" else "react"
            code = fence.groupValues[2].trim()
        } else {
            val lower = content.lowercase()
            val htmlIdx = listOf("<!doctype html", "<html").map { lower.indexOf(it) }.filter { it >= 0 }.minOrNull()
            if (htmlIdx != null) { kind = "html"; code = content.substring(htmlIdx).trim() }
            else return null
        }
        if (code.isBlank()) return null
        return JSONObject().put("kind", kind).put("title", "Web page").put("content", code).put("url", "").toString()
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
            append("Leader: $leaderName assigned this task. Result goes to $leaderName.")
            append("\nOutput information: diagrams/charts/tables/code are shown in the in-chat output window via draw_diagram/draw_chart/show_output. When the user asks to draw/make/show a diagram, flowchart or architecture map - including misspellings like 'dia gram', 'diagramm' or 'digram' - draw_diagram with node/edge content renders the diagram window. Mermaid, ASCII or arrow-chain text (A \u2192 B \u2192 C) in chat does not render as a diagram, and saying 'rendered in the output window' without calling the tool shows nothing. The window is only a viewpoint - draw freely at full scale, any size, user pans/zooms 10-1000%.\nWeb page function: when the user asks to create/make/build a web page, website, landing page, React page or UI page, show_output with kind=html and content as one complete self-contained HTML file (inline CSS and JS), or kind=react with the full component, renders the real page in a preview card with Preview/Code icon toggle. Code text in chat alone renders as a code card. Page design is independent of this app: its colours, layout and style belong to the page topic, separate from the app interface.")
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
