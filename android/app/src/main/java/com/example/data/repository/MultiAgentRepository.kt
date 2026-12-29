package com.example.data.repository

import com.example.data.local.AgentEntity
import com.example.data.local.AppDatabase
import com.example.data.local.AppPreferences
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatThreadEntity
import com.example.data.local.McpServerEntity
import com.example.data.local.ModelEntryEntity
import com.example.data.local.TelemetryEventEntity
import com.example.data.network.EndpointClient
import com.example.data.network.FetchModelsResult
import com.example.data.network.McpTestResult
import com.example.data.network.ParsedMcpImportResult
import com.example.data.network.PingResult
import com.example.data.network.SimpleChatTurn
import kotlinx.coroutines.flow.Flow
import java.util.UUID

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

    suspend fun deleteAgent(agentId: String) = db.agentDao().deleteById(agentId)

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
                        lastTestedAt = prev.lastTestedAt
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

    suspend fun sendMessageWithDelegation(
        thread: ChatThreadEntity,
        activeAgent: AgentEntity,
        allAgents: List<AgentEntity>,
        promptText: String,
        attachmentName: String? = null,
        attachmentMimeType: String? = null
    ): SendMessageOutcome {
        val now = System.currentTimeMillis()
        val userMsg = ChatMessageEntity(
            id = UUID.randomUUID().toString(),
            threadId = thread.id,
            senderType = "USER",
            agentId = activeAgent.id,
            content = promptText,
            attachmentName = attachmentName,
            attachmentMimeType = attachmentMimeType,
            createdAt = now
        )
        db.chatDao().insertMessage(userMsg)

        val updatedTitle = if (thread.title == "New chat") {
            promptText.take(36).trim().ifBlank { "New chat" }
        } else thread.title
        db.chatDao().upsertThread(thread.copy(title = updatedTitle, updatedAt = now))

        val priorMessages = db.chatDao().getMessages(thread.id)
        val turns = mutableListOf<SimpleChatTurn>()

        val configuredEmployees = allAgents.filter { !it.isLeader && it.isConfigured }
        if (activeAgent.isLeader && configuredEmployees.isNotEmpty()) {
            val roster = configuredEmployees.joinToString("\n") {
                "- ${it.name} (model: ${it.selectedModel}, role: ${it.role})"
            }
            turns.add(
                SimpleChatTurn(
                    role = "system",
                    content = """
                        You are ${activeAgent.name}, the Leader orchestrating a team of specialized Employee AI agents.
                        Configured employees:
                        $roster
                        If the user asks to consult, ask, or delegate work to a specific employee, emit a single block:
                        [[DELEGATE:Exact Employee Name]] concise question for the employee [[/DELEGATE]]
                        Otherwise answer directly and concisely.
                    """.trimIndent()
                )
            )
        } else {
            turns.add(
                SimpleChatTurn(
                    role = "system",
                    content = "You are ${activeAgent.name} (${activeAgent.role}). Answer clearly and concisely."
                )
            )
        }

        priorMessages.takeLast(14).forEach { m ->
            when (m.senderType) {
                "USER" -> {
                    val attNote = if (!m.attachmentName.isNullOrBlank()) "\n[Attached: ${m.attachmentName}]" else ""
                    turns.add(SimpleChatTurn("user", m.content + attNote))
                }
                "AGENT" -> turns.add(SimpleChatTurn("assistant", m.content))
            }
        }

        val primaryRes = client.sendChatCompletion(activeAgent, turns)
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

        var finalContent = primaryRes.content
        var delegationSummary: String? = null
        var totalPromptTok = primaryRes.promptTokens
        var totalCompletionTok = primaryRes.completionTokens
        var totalLatency = primaryRes.latencyMs

        // Check for real Leader -> Employee delegation tag
        val delegateRegex = Regex("\\[\\[DELEGATE:([^\\]]+)\\]\\]([\\s\\S]*?)\\[\\[/DELEGATE\\]\\]")
        val match = delegateRegex.find(primaryRes.content)
        if (activeAgent.isLeader && match != null) {
            val targetName = match.groupValues[1].trim()
            val taskText = match.groupValues[2].trim()
            val targetEmployee = configuredEmployees.firstOrNull {
                it.name.equals(targetName, ignoreCase = true) ||
                    it.name.contains(targetName, ignoreCase = true)
            }
            if (targetEmployee != null && taskText.isNotBlank()) {
                val empRes = client.sendChatCompletion(
                    targetEmployee,
                    listOf(
                        SimpleChatTurn("system", "You are ${targetEmployee.name} (${targetEmployee.role}), reporting back to ${activeAgent.name}."),
                        SimpleChatTurn("user", taskText)
                    )
                )
                val empTime = System.currentTimeMillis()
                db.telemetryDao().insert(
                    TelemetryEventEntity(
                        agentId = targetEmployee.id,
                        modelId = targetEmployee.selectedModel,
                        callType = "DELEGATION",
                        success = empRes.success,
                        statusCode = empRes.statusCode,
                        latencyMs = empRes.latencyMs,
                        promptTokens = empRes.promptTokens,
                        completionTokens = empRes.completionTokens,
                        wasDelegated = true,
                        timestamp = empTime
                    )
                )
                totalPromptTok += empRes.promptTokens
                totalCompletionTok += empRes.completionTokens
                totalLatency += empRes.latencyMs
                if (empRes.success) {
                    db.agentDao().upsert(targetEmployee.copy(lastActiveAt = empTime, lastPingPassed = true, lastPingLatencyMs = empRes.latencyMs))
                    val quoted = empRes.content.lines().joinToString("\n") { "> $it" }
                    finalContent = "Here's what **${targetEmployee.name}** (${targetEmployee.provider} · `${targetEmployee.selectedModel}`) replied:\n\n$quoted"
                    delegationSummary = "Delegated to ${targetEmployee.name} · ${empRes.latencyMs}ms"
                } else {
                    finalContent = "Attempted to delegate to **${targetEmployee.name}**, but the request failed: ${empRes.error}"
                    delegationSummary = "Delegation failed (${targetEmployee.name})"
                }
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
            promptTokens = totalPromptTok,
            completionTokens = totalCompletionTok,
            latencyMs = totalLatency,
            createdAt = System.currentTimeMillis()
        )
        db.chatDao().insertMessage(replyMsg)
        db.chatDao().upsertThread(thread.copy(title = updatedTitle, updatedAt = replyMsg.createdAt))
        return SendMessageOutcome(userMsg, replyMsg)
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
        db.agentDao().clearAll()
        db.agentDao().upsertAll(AppDatabase.defaultAgentSeeds())
        prefs.clearSelections()
    }
}
