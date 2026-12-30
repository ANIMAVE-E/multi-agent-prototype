package com.example.data.repository

import com.example.data.local.AgentEntity
import com.example.data.local.AppDatabase
import com.example.data.local.AppPreferences
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatThreadEntity
import com.example.data.local.McpServerEntity
import com.example.data.local.ModelEntryEntity
import com.example.data.local.ArtifactEntity
import com.example.data.local.PipelineRunEntity
import com.example.data.local.RunTraceEntity
import com.example.data.local.TelemetryEventEntity
import com.example.data.local.EventLogEntity
import com.example.data.local.BlackboardEntryEntity
import com.example.data.local.PeerMessageEntity
import com.example.data.network.AgentToolDefinition
import com.example.data.network.ChatCompletionResult
import com.example.data.network.EndpointClient
import com.example.data.network.FetchModelsResult
import com.example.data.network.McpTestResult
import com.example.data.network.ParsedMcpImportResult
import com.example.data.network.PingResult
import com.example.data.network.SimpleChatTurn
import com.example.data.network.ToolCallRequest
import com.example.data.network.WorkspaceClient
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
    val workspaceClient = WorkspaceClient()
    val workspaceUrl: Flow<String> = prefs.workspaceUrl
    val workspaceToken: Flow<String> = prefs.workspaceToken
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
    val eventLog: Flow<List<EventLogEntity>> = db.eventLogDao().observeRecent(200)

    suspend fun logEvent(type: String, actor: String = "", detail: String = "", runId: String = "", threadId: String = "") {
        runCatching {
            db.eventLogDao().insert(EventLogEntity(
                eventId = UUID.randomUUID().toString(), runId = runId, threadId = threadId,
                type = type, actor = actor, detail = detail.take(500),
                refHash = if (detail.length > 500) ArchCore.sha256(detail) else "",
                createdAt = System.currentTimeMillis()))
        }
    }

    /** Crash recovery: unfinished runs become interrupted/unknown, never silently resumed. */
    suspend fun recoverInterruptedRuns() {
        runCatching {
            val unfinished = db.eventLogDao().unfinishedRuns()
            unfinished.forEach { ev ->
                logEvent("run_interrupted", ev.actor, "interrupted/unknown after restart; Leader wakeup", ev.runId, ev.threadId)
            }
            if (unfinished.isNotEmpty()) db.runTraceDao().markRunningInterrupted()
        }
    }

    fun setIntervention(value: String) { AgentRuntime.intervention = value }
    fun setGuardMode(mode: String) { AgentRuntime.guardMode = if (mode.equals("pause", true)) "pause" else "warn" }
    fun setRunPriority(priority: String) { AgentRuntime.runPriority = priority }

    val sharedContextCache = SharedContextCache(maxEntries = 64)
    val pendingAppAction = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    private val chatbotAttemptsCounter = AtomicInteger(0)

    fun observeMessages(threadId: String): Flow<List<ChatMessageEntity>> =
        db.chatDao().observeMessages(threadId)

    fun observeModelsForAgent(agentId: String): Flow<List<ModelEntryEntity>> =
        db.modelEntryDao().observeByAgent(agentId)

    suspend fun ensureSeeded() {
        recoverInterruptedRuns()
        if (db.agentDao().getAll().isEmpty()) {
            db.agentDao().upsertAll(AppDatabase.defaultAgentSeeds())
        }
    }

    suspend fun setDarkTheme(dark: Boolean) = prefs.setDarkTheme(dark)
    suspend fun setActiveThreadId(id: String?) = prefs.setActiveThreadId(id)
    suspend fun setActiveAgentId(id: String) = prefs.setActiveAgentId(id)

    suspend fun saveAgent(agent: AgentEntity) = db.agentDao().upsert(agent)

    suspend fun saveWorkspaceConfig(url: String, token: String) =
        prefs.setWorkspaceConfig(WorkspaceClient.normalizeBaseUrl(url), token)

    /** Real GET /info with the given (unsaved or saved) values. Honest result text. */
    suspend fun testWorkspaceConnection(url: String, token: String): String {
        val cleanUrl = WorkspaceClient.normalizeBaseUrl(url)
        if (cleanUrl.isBlank() || token.isBlank())
            return "Not configured: enter both the workspace URL and token."
        if (!WorkspaceClient.isValidHttpUrl(cleanUrl))
            return "Workspace URL is not a valid http(s) URL."
        val res = workspaceClient.info(cleanUrl, token.trim())
        return if (res.optBoolean("success")) {
            val detail = res.optJSONObject("info")?.toString() ?: res.toString()
            "Connected to ${WorkspaceClient.hostOf(cleanUrl)} — " + detail.take(300)
        } else {
            res.optString("error").ifBlank { "Workspace connection failed." }
        }
    }

    private suspend fun workspaceState(): String {
        val (url, token) = prefs.workspaceConfig()
        val configured = url.isNotBlank() && token.isNotBlank()
        return AgentRuntime.workspaceStateText(configured, WorkspaceClient.hostOf(url))
    }

    private fun workspaceNotConfigured(): String = JSONObject()
        .put("success", false).put("available", false).put("configured", false)
        .put("error", "Workspace not configured. The user adds the workspace URL and token in Agent Settings → Workspace.")
        .toString()

    /**
     * workspace_* tools (Leader + Employees). Project-based: exec/files/git
     * are scoped by projectId; optional employeeId is a sub-directory inside
     * the project. Token never appears in output.
     */
    internal suspend fun handleWorkspaceTool(toolName: String, args: JSONObject): String {
        val (url, token) = prefs.workspaceConfig()
        if (url.isBlank() || token.isBlank()) return workspaceNotConfigured()
        if (!WorkspaceClient.isValidHttpUrl(url)) return JSONObject().put("success", false)
            .put("error", "Workspace URL is not a valid http(s) URL. Check Agent Settings → Workspace.").toString()
        val host = WorkspaceClient.hostOf(url)
        fun err(msg: String) = JSONObject().put("success", false).put("error", msg).toString()
        fun projectId(): String = args.optString("projectId").trim()
            .ifBlank { args.optString("project").trim() }
        fun employeeId(): String = WorkspaceClient.sanitizeSubdir(
            args.optString("employeeId").ifBlank { args.optString("employee") })
        fun requireProject(): String? {
            val pid = projectId()
            if (pid.isBlank()) return err("projectId is required: create or open a project first with workspace_project.")
            if (pid.contains("/") || pid.contains("..")) return err("projectId must be a project id, not a path.")
            return null
        }
        return when (toolName) {
            "workspace_info" -> {
                val res = workspaceClient.info(url, token)
                if (res.optBoolean("success")) JSONObject().put("success", true)
                    .put("available", true).put("configured", true).put("host", host)
                    .put("info", res).toString()
                else res.put("available", false).put("configured", true).put("host", host).toString()
            }
            "workspace_project" -> when (args.optString("action").trim().lowercase()) {
                "create" -> {
                    val pid = projectId(); val name = args.optString("name").trim()
                    if (pid.isBlank() && name.isBlank()) err("workspace_project create needs a name and/or projectId.")
                    else workspaceClient.createProject(url, token, pid, name).toString()
                }
                "list" -> workspaceClient.listProjects(url, token).toString()
                "open" -> {
                    val pid = projectId()
                    if (pid.isBlank()) err("workspace_project open needs projectId (or list/create first).")
                    else {
                        val listed = workspaceClient.listProjects(url, token)
                        if (!listed.optBoolean("success")) listed.toString()
                        else {
                            val projects = listed.optJSONArray("projects")
                                ?: listed.optJSONArray("result")
                                ?: listed.optJSONArray("items")
                            var found: JSONObject? = null
                            if (projects != null) for (i in 0 until projects.length()) {
                                val pr = projects.optJSONObject(i) ?: continue
                                val id = pr.optString("projectId").ifBlank { pr.optString("id") }
                                if (id.equals(pid, true) || pr.optString("name").equals(pid, true)) { found = pr; break }
                            }
                            if (found != null) JSONObject().put("success", true)
                                .put("opened", pid).put("project", found).toString()
                            else err("Project '$pid' not found on the workspace server. Create it with workspace_project action=create, or list projects.")
                        }
                    }
                }
                else -> err("workspace_project action must be create, list or open.")
            }
            "workspace_exec" -> {
                requireProject()?.let { return it }
                val command = args.optString("command")
                if (command.isBlank()) err("workspace_exec needs a command.")
                else {
                    val timeoutMs = args.optLong("timeoutMs", 0L)
                        .let { if (it <= 0L) 120_000L else it }
                    workspaceClient.exec(url, token, projectId(), employeeId(), command, timeoutMs)
                        .put("projectId", projectId()).toString()
                }
            }
            "workspace_files" -> {
                requireProject()?.let { return it }
                val path = args.optString("path").trim()
                when (args.optString("action").trim().lowercase()) {
                    "list" -> workspaceClient.listFiles(url, token, projectId(), employeeId(), path).toString()
                    "read" -> if (path.isBlank()) err("workspace_files read needs a path.")
                        else workspaceClient.readFile(url, token, projectId(), employeeId(), path).toString()
                    "write" -> when {
                        path.isBlank() -> err("workspace_files write needs a path.")
                        !args.has("content") -> err("workspace_files write needs content.")
                        else -> workspaceClient.writeFile(url, token, projectId(), employeeId(), path, args.optString("content")).toString()
                    }
                    else -> err("workspace_files action must be list, read or write.")
                }
            }
            "workspace_git" -> {
                requireProject()?.let { return it }
                val action = args.optString("action").trim().lowercase()
                val gitUrl = args.optString("url").trim()
                val message = args.optString("message").trim()
                when {
                    action !in setOf("clone", "status", "diff", "commit") ->
                        err("workspace_git action must be clone, status, diff or commit.")
                    action == "clone" && gitUrl.isBlank() -> err("workspace_git clone needs a url.")
                    action == "commit" && message.isBlank() -> err("workspace_git commit needs a message.")
                    else -> workspaceClient.git(url, token, projectId(), employeeId(), action, gitUrl, message).toString()
                }
            }
            else -> err("Unknown workspace tool '$toolName'")
        }
    }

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

    private val EMPLOYEE_TOOL_NAMES = setOf("draw_diagram", "show_output", "draw_chart", "mcp_call", "create_artifact", "blackboard_post", "blackboard_read", "peer_message", "artifact_list", "artifact_get", "artifact_fork", "artifact_diff", "capacity_info", "workspace_info", "workspace_project", "workspace_exec", "workspace_files", "workspace_git")

    internal fun mainAgentTools(): List<AgentToolDefinition> = listOf(
        AgentToolDefinition("create_employee","Create a new Employee agent. name, role, model and effort are required choices; provider/baseUrl/persona/context/chatbotLink are optional data. Same-provider key inheritance is a runtime fact.", """{"type":"object","properties":{"name":{"type":"string"},"role":{"type":"string"},"persona":{"type":"string"},"context":{"type":"string"},"provider":{"type":"string"},"baseUrl":{"type":"string"},"model":{"type":"string"},"effort":{"type":"string","enum":["Low","Medium","High","Max"]},"chatbotLink":{"type":"string"}},"required":["name","role","model","effort"]}"""),
        AgentToolDefinition("update_employee","Update an existing Employee (name/role/persona/context/provider/model/effort/chatbotLink).", """{"type":"object","properties":{"employee":{"type":"string"},"name":{"type":"string"},"role":{"type":"string"},"persona":{"type":"string"},"context":{"type":"string"},"provider":{"type":"string"},"baseUrl":{"type":"string"},"model":{"type":"string"},"effort":{"type":"string","enum":["Low","Medium","High","Max"]},"chatbotLink":{"type":"string"}},"required":["employee"]}"""),
        AgentToolDefinition("delete_employee","Delete an Employee by name. Leader deletion is not available. confirm=true records user consent.", """{"type":"object","properties":{"employee":{"type":"string"},"confirm":{"type":"boolean"}},"required":["employee"]}"""),
        AgentToolDefinition("give_task_to_agent","Assign a task to a configured Employee. Result returns with an internal artifact_id. max_steps bounds the run.", """{"type":"object","properties":{"employee":{"type":"string"},"task":{"type":"string"},"modelOverride":{"type":"string"},"effortOverride":{"type":"string"},"max_steps":{"type":"integer"}},"required":["employee","task"]}"""),
        AgentToolDefinition("inspect_run","Read the recorded step trace for a run_id (latest run in this chat when omitted).", """{"type":"object","properties":{"run_id":{"type":"string"}},"required":[]}"""),
        AgentToolDefinition("continue_run","Load a previous run trace by run_id so work continues from recorded state.", """{"type":"object","properties":{"run_id":{"type":"string"}},"required":["run_id"]}"""),
        AgentToolDefinition("create_artifact","Store an artifact (type/title/content). Visibility internal is Leader-visible; published is user-visible.", """{"type":"object","properties":{"type":{"type":"string"},"title":{"type":"string"},"content":{"type":"string"},"visibility":{"type":"string","enum":["internal","published"]}},"required":["type","content"]}"""),
        AgentToolDefinition("publish_artifact","Publish an internal artifact by artifact_id; its content renders as the in-chat card, unchanged.", """{"type":"object","properties":{"artifact_id":{"type":"string"}},"required":["artifact_id"]}"""),
        AgentToolDefinition("plan_pipeline","Optional: validate a DAG of Contract Packs (dependencies/cycles/critical path).", """{"type":"object","properties":{"tasks":{"type":"array","items":{"type":"object","properties":{"id":{"type":"string"},"owner":{"type":"string"},"instruction":{"type":"string"}}}}},"required":["tasks"]}"""),
        AgentToolDefinition("run_pipeline","Optional: execute a validated DAG pipeline in parallel with checker/cache.", """{"type":"object","properties":{"tasks":{"type":"array","items":{"type":"object","properties":{"id":{"type":"string"},"owner":{"type":"string"},"instruction":{"type":"string"}}}},"maxConcurrency":{"type":"integer"},"tokenBudget":{"type":"integer"}},"required":[]}"""),
        AgentToolDefinition("site_access","Read app access data: agents with model datasheets and full persona (keys masked), artifacts, runs, MCP servers, threads, limits.", """{"type":"object","properties":{},"required":[]}"""),
        AgentToolDefinition("show_output","Render output in the in-chat window and store it as a published artifact. kind=html with a complete self-contained HTML file, or kind=react with a full component, renders a Preview/Code card. kind=diagram content is node/edge lines. The window is a viewpoint: any size, pan/zoom 10-1000%.", """{"type":"object","properties":{"kind":{"type":"string"},"title":{"type":"string"},"content":{"type":"string"},"url":{"type":"string"}},"required":["kind","content"]}"""),
        AgentToolDefinition("draw_diagram","Render a diagram card. Content format: one node/edge per line, e.g. A[Title|detail] -->|label| B{Decision?}. 'dia gram' is a diagram request spelling. Text diagrams are text; this function renders the card. Window is a viewpoint, pan/zoom 10-1000%.", """{"type":"object","properties":{"title":{"type":"string"},"content":{"type":"string"}},"required":["content"]}"""),
        AgentToolDefinition("draw_chart","Render a chart card. Content: label:value lines.", """{"type":"object","properties":{"title":{"type":"string"},"content":{"type":"string"}},"required":["content"]}"""),
        AgentToolDefinition("app_action","App actions: delete_chat/new_chat/clear_chat (confirm=true records user consent for delete/clear), clear_diagram/clear_chart/clear_output, open_section, open_settings, set_own_model, set_own_effort.", """{"type":"object","properties":{"action":{"type":"string","enum":["delete_chat","new_chat","clear_chat","clear_diagram","clear_chart","clear_output","open_section","open_settings","set_own_model","set_own_effort"]},"threadId":{"type":"string"},"section":{"type":"string"},"employee":{"type":"string"},"model":{"type":"string"},"effort":{"type":"string"},"confirm":{"type":"boolean"}},"required":["action"]}"""),
        AgentToolDefinition("mcp_call","Call a tool on a connected MCP server.", """{"type":"object","properties":{"server":{"type":"string"},"tool":{"type":"string"},"arguments":{"type":"object","properties":{}}},"required":["server","tool"]}"""),
        AgentToolDefinition("blackboard_post","Post a versioned entry to the shared blackboard for all agents.", """{"type":"object","properties":{"title":{"type":"string"},"content":{"type":"string"}},"required":["content"]}"""),
        AgentToolDefinition("blackboard_read","Read recent shared blackboard entries.", """{"type":"object","properties":{},"required":[]}"""),
        AgentToolDefinition("peer_message","Send a logged direct message to another agent by name.", """{"type":"object","properties":{"to":{"type":"string"},"content":{"type":"string"}},"required":["to","content"]}"""),
        AgentToolDefinition("artifact_list","List recent artifacts with id/version/bundle.", """{"type":"object","properties":{},"required":[]}"""),
        AgentToolDefinition("artifact_get","Get an artifact by artifact_id with full content.", """{"type":"object","properties":{"artifact_id":{"type":"string"}},"required":["artifact_id"]}"""),
        AgentToolDefinition("artifact_fork","Fork an artifact into a new version (optional new content).", """{"type":"object","properties":{"artifact_id":{"type":"string"},"content":{"type":"string"}},"required":["artifact_id"]}"""),
        AgentToolDefinition("artifact_diff","Line diff between two artifacts by id.", """{"type":"object","properties":{"a":{"type":"string"},"b":{"type":"string"}},"required":["a","b"]}"""),
        AgentToolDefinition("capacity_info","Live capacity facts: slots, queue, priority, guard/checker mode. No fixed caps.", """{"type":"object","properties":{},"required":[]}"""),
        AgentToolDefinition("workspace_info","Live state of the user's workspace server (project folders on their VM), or a clear not-configured/unreachable error.", """{"type":"object","properties":{},"required":[]}"""),
        AgentToolDefinition("workspace_project","Projects on the workspace server: action=create (name and/or projectId) makes a project folder, list shows projects, open (projectId) opens an existing project.", """{"type":"object","properties":{"action":{"type":"string","enum":["create","list","open"]},"projectId":{"type":"string"},"name":{"type":"string"}},"required":["action"]}"""),
        AgentToolDefinition("workspace_exec","Run a shell command inside a workspace project. projectId scopes it; optional employeeId is a sub-directory inside the project. Returns real stdout/stderr/exit from the server.", """{"type":"object","properties":{"projectId":{"type":"string"},"employeeId":{"type":"string"},"command":{"type":"string"},"timeoutMs":{"type":"integer"}},"required":["projectId","command"]}"""),
        AgentToolDefinition("workspace_files","Files inside a workspace project: action=list|read|write with a path relative to the project (or to the optional employeeId sub-directory); write takes content.", """{"type":"object","properties":{"projectId":{"type":"string"},"employeeId":{"type":"string"},"action":{"type":"string","enum":["list","read","write"]},"path":{"type":"string"},"content":{"type":"string"}},"required":["projectId","action"]}"""),
        AgentToolDefinition("workspace_git","Git inside a workspace project: action=clone (url), status, diff, commit (message). Optional employeeId sub-directory.", """{"type":"object","properties":{"projectId":{"type":"string"},"employeeId":{"type":"string"},"action":{"type":"string","enum":["clone","status","diff","commit"]},"url":{"type":"string"},"message":{"type":"string"}},"required":["projectId","action"]}"""),
        AgentToolDefinition("guard_set","Set Guard mode: warn (default) or pause (explicit only). Checker: advisory or enforce.", """{"type":"object","properties":{"mode":{"type":"string","enum":["warn","pause"]},"checker":{"type":"string","enum":["advisory","enforce"]}},"required":[]}"""),
        AgentToolDefinition("tool_scope_set","Leader sets an Employee MCP tool scope (comma server or server/tool; empty = all).", """{"type":"object","properties":{"employee":{"type":"string"},"scope":{"type":"string"}},"required":["employee"]}"""),
        AgentToolDefinition("run_fork","Fork current chat/run into a new thread sharing history by copy, logged with parent ref.", """{"type":"object","properties":{"title":{"type":"string"}},"required":[]}""")
    )

    /** Employees: output + internal artifacts + MCP + workspace. No app_action, no Leader tools. */
    internal fun employeeTools(): List<AgentToolDefinition> =
        mainAgentTools().filter { it.name in EMPLOYEE_TOOL_NAMES }

    internal fun workspaceTools(): List<AgentToolDefinition> =
        mainAgentTools().filter { it.name.startsWith("workspace_") }

    internal fun buildTurnsForRequest(
        activeAgent: AgentEntity,
        configuredEmployees: List<AgentEntity>,
        priorHistory: List<ChatMessageEntity>,
        currentUserMessage: ChatMessageEntity,
        enabledMcpServers: List<McpServerEntity> = emptyList(),
        leaderName: String = "Main Agent",
        workspaceState: String = AgentRuntime.workspaceStateText(false, "")
    ): List<SimpleChatTurn> {
        val turns = mutableListOf<SimpleChatTurn>()

        val systemContent = if (activeAgent.isLeader) {
            AgentRuntime.leaderManifest(activeAgent, configuredEmployees, enabledMcpServers, workspaceState)
        } else {
            AgentRuntime.employeeManifest(activeAgent, leaderName, workspaceState)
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
            .let { ParityCore.dedupeMessages(priorHistory).size; it }.takeLast(14)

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

        if (thread.projectId.isBlank()) {
            ParityCore.parseRepoLink(safePrompt)?.let { (o, r) ->
                db.chatDao().upsertThread(thread.copy(projectId = "$o-$r", updatedAt = now))
            }
        }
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
            leaderName = leaderName,
            workspaceState = workspaceState()
        ).toMutableList()

        // Small-task fast path: direct reply, no pipeline/VM tool overhead offered.
        // Leader free will intact for bigger work (full tools then).
        val fastPath = ParityCore.isSmallTask(safePrompt) && !ParityCore.needsVm(safePrompt)
        val toolsToOffer = when {
            fastPath -> emptyList()
            activeAgent.isLeader -> mainAgentTools()
            else -> employeeTools()
        }
        val runId = "run-" + UUID.randomUUID().toString().take(8)
        var traceStep = 0
        suspend fun trace(actor: String, action: String, status: String, detail: String = "", tokens: Int = 0) {
            traceStep++
            runCatching { db.runTraceDao().insert(RunTraceEntity(runId = runId, threadId = thread.id,
                stepIndex = traceStep, actor = actor, action = action, status = status,
                detail = detail.take(300), tokens = tokens, createdAt = System.currentTimeMillis())) }
            logEvent(action, actor, "$status $detail".trim(), runId, thread.id)
        }
        trace(activeAgent.name, "run_start", "started", safePrompt.take(120))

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
                cachedTokens = primaryRes.cachedTokens,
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
            while (true) {
                when {
                    AgentRuntime.intervention == "cancel" -> {
                        trace(activeAgent.name, "intervention", "cancelled", "user cancel")
                        logEvent("intervention", activeAgent.name, "cancel", runId, thread.id)
                        AgentRuntime.intervention = ""
                        finalContent = (finalContent.ifBlank { "Run cancelled." }) + "\n\n[cancelled by user · run_id=$runId]"
                        break
                    }
                    AgentRuntime.intervention == "pause" -> {
                        trace(activeAgent.name, "intervention", "paused", "user pause")
                        logEvent("intervention", activeAgent.name, "pause", runId, thread.id)
                        AgentRuntime.intervention = ""
                        finalContent = (finalContent.ifBlank { "Run paused." }) + "\n\n[paused by user · run_id=$runId · continue_run available]"
                        break
                    }
                    AgentRuntime.intervention.startsWith("steer:") -> {
                        val steer = AgentRuntime.intervention.removePrefix("steer:")
                        AgentRuntime.intervention = ""
                        logEvent("intervention", activeAgent.name, "steer: $steer", runId, thread.id)
                        turns.add(SimpleChatTurn(role = "user", content = "User steering: $steer"))
                    }
                }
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
                    trace(activeAgent.name, toolReq.name, "called")
                    val toolOutput: String = if (!activeAgent.isLeader &&
                        toolReq.name.trim().lowercase() !in EMPLOYEE_TOOL_NAMES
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
                            val maxSteps = args.optInt("max_steps", 0) // information only, no cap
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
                                    tier = null,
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
                                    val artType = webpageJsonFromReply(empOutcome.content)?.let { JSONObject(it).optString("kind", "text") } ?: "text"
                                    val artContent = webpageJsonFromReply(empOutcome.content)?.let { JSONObject(it).optString("content") } ?: empOutcome.content
                                    val artifact = ArtifactEntity(id = "art-" + UUID.randomUUID().toString().take(8),
                                        threadId = thread.id, type = artType, title = targetEmp.name + " result",
                                        content = artContent, provenance = targetEmp.name + "/" + empOutcome.effectiveModel,
                                        visibility = "internal", createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis())
                                    runCatching { db.artifactDao().upsert(artifact) }
                                    trace(targetEmp.name, "artifact_internal", "stored", artifact.id)
                                    JSONObject()
                                        .put("success", true)
                                        .put("artifact_id", artifact.id)
                                        .put("artifact_visibility", "internal")
                                        .put("max_steps", maxSteps)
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
                            val shownKind = argsObj.optString("kind", "diagram")
                            val artifact = ArtifactEntity(id = "art-" + UUID.randomUUID().toString().take(8),
                                threadId = thread.id, type = shownKind, title = argsObj.optString("title"),
                                content = argsObj.optString("content"), provenance = activeAgent.name,
                                visibility = "published", createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis())
                            runCatching { db.artifactDao().upsert(artifact) }
                            JSONObject().put("success", true).put("shown", shownKind).put("artifact_id", artifact.id).toString()
                        }

                        "inspect_run", "continue_run" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val rid = a.optString("run_id").trim().ifBlank {
                                db.runTraceDao().latestForThread(thread.id)?.runId ?: runId
                            }
                            val steps = db.runTraceDao().getByRun(rid)
                            if (steps.isEmpty()) JSONObject().put("success", false).put("error", "run not found: $rid").toString()
                            else JSONObject(AgentRuntime.traceJson(rid, steps)).put("success", true)
                                .put("mode", if (toolReq.name == "continue_run") "continue" else "inspect").toString()
                        }

                        "create_artifact" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val visibility = if (activeAgent.isLeader) a.optString("visibility", "internal") else "internal"
                            val newId = "art-" + UUID.randomUUID().toString().take(8)
                            val artifact = ArtifactEntity(id = newId,
                                threadId = thread.id, type = a.optString("type", "text"), title = a.optString("title"),
                                content = a.optString("content"), provenance = activeAgent.name,
                                visibility = visibility, createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
                                bundleId = newId, author = activeAgent.name, runId = runId,
                                contentHash = ArchCore.sha256(a.optString("content")))
                            db.artifactDao().upsert(artifact)
                            if (visibility == "published") diagramJson = AgentRuntime.publishedCardJson(artifact)
                            JSONObject(AgentRuntime.artifactJson(artifact)).put("success", true).toString()
                        }

                        "publish_artifact" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val artifact = db.artifactDao().getById(a.optString("artifact_id").trim())
                            if (artifact == null) JSONObject().put("success", false).put("error", "artifact not found").toString()
                            else {
                                val published = artifact.copy(visibility = "published", updatedAt = System.currentTimeMillis())
                                db.artifactDao().upsert(published)
                                diagramJson = if (published.type == "diagram") {
                                    MermaidDiagram.diagramJsonFromToolContent(published.content, published.title)
                                        ?: AgentRuntime.publishedCardJson(published)
                                } else AgentRuntime.publishedCardJson(published)
                                JSONObject(AgentRuntime.artifactJson(published)).put("success", true).put("published", true).toString()
                            }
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
                            val missing = listOf("name", "role", "model", "effort").filter { a.optString(it).isBlank() }
                            if (missing.isNotEmpty()) {
                                JSONObject().put("success", false).put("error", "required choices missing: ${missing.joinToString(",")}").toString()
                            } else {
                            val empName = a.optString("name").trim()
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
                                selectedModel = a.optString("model").trim(),
                                thinkingEffort = a.optString("effort").trim(),
                                persona = a.optString("persona"), customContext = a.optString("context"),
                                chatbotLink = a.optString("chatbotLink"), sortOrder = allNow.size
                            )
                            db.agentDao().upsert(entity)
                            if (entity.selectedModel.isNotBlank()) runCatching { addManualModel(entity.id, entity.selectedModel, true) }
                            delegationSummary = "Created employee ${entity.name}"
                            JSONObject().put("success", true).put("created", entity.name).put("provider", entity.provider).put("model", entity.selectedModel).put("effort", entity.thinkingEffort).put("configured", entity.isConfigured).toString()
                            }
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
                                val versioned = upd.copy(configVersion = target.configVersion + 1)
                                db.agentDao().upsert(versioned)
                                logEvent("config_change", activeAgent.name, "${upd.name} config v${versioned.configVersion}", runId, thread.id)
                                JSONObject().put("success", true).put("updated", upd.name).put("configVersion", versioned.configVersion).toString()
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
                            agentsNow.forEach { ag -> arr.put(JSONObject().put("name", ag.name).put("role", ag.role).put("provider", ag.provider).put("model", ag.selectedModel).put("effort", ag.thinkingEffort).put("configured", ag.isConfigured).put("datasheet", AgentRuntime.modelDatasheet(ag)).put("persona", ag.persona).put("context", ag.customContext).put("apiKey", if (ag.apiKey.isBlank()) "not set" else "set (masked)")) }
                            val artifacts = org.json.JSONArray(db.artifactDao().getByThread(thread.id).map { JSONObject(AgentRuntime.artifactJson(it)) })
                            JSONObject().put("agents", arr).put("artifacts", artifacts).put("run_id", runId)
                                .put("capacity", JSONObject().put("slots", ArchCore.capacitySlots(Runtime.getRuntime().availableProcessors(), 256)).put("priority", AgentRuntime.runPriority).put("guardMode", AgentRuntime.guardMode).put("checkerMode", AgentRuntime.checkerMode).put("tokenLimit", "none").put("maxAgents", "none - capacity waves"))
                                .put("workspace", run {
                                    val (wsUrl, wsToken) = prefs.workspaceConfig()
                                    val configured = wsUrl.isNotBlank() && wsToken.isNotBlank()
                                    JSONObject().put("configured", configured).put("available", configured)
                                        .put("host", WorkspaceClient.hostOf(wsUrl))
                                        .put("token", if (wsToken.isBlank()) "not set" else "set (masked)")
                                        .put("state", if (configured) "configured - workspace_info checks the live server; project-based folders via workspace_project/workspace_exec/workspace_files/workspace_git" else "not configured - user adds workspace URL and token in Agent Settings")
                                })
                                .put("eventSeq", db.eventLogDao().maxSeq() ?: 0)
                                .put("sync", JSONObject().put("state", "live-local").put("resume", "export events since seq"))
                                .put("mcpServers", org.json.JSONArray(enabledMcp.map { it.name })).put("threads", org.json.JSONArray(db.chatDao().observeThreadsSnapshot().map { JSONObject().put("id", it.id).put("title", it.title) })).put("currentThreadId", thread.id).put("tools", org.json.JSONArray(mainAgentTools().map { it.name })).toString()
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
                            else if (!ArchCore.scopeAllows(activeAgent.toolScope, server.name, a.optString("tool"))) {
                                logEvent("mcp_scope_blocked", activeAgent.name, "${server.name}/${a.optString("tool")}", runId, thread.id)
                                JSONObject().put("success", false).put("error", "Tool outside Leader-set scope for ${activeAgent.name}").toString()
                            } else {
                                val out = client.callMcpTool(server, a.optString("tool"), a.optJSONObject("arguments") ?: JSONObject())
                                if (out.contains("failed", true) || out.contains("unreachable", true) || out.contains("error", true)) {
                                    logEvent("mcp_disconnect", activeAgent.name, "${server.name}/${a.optString("tool")} interrupted/unknown - Leader wakeup, no silent retry", runId, thread.id)
                                    runCatching { db.mcpDao().upsert(server.copy(connectionStatus = "FAILED", lastError = out.take(200), lastCheckedAt = System.currentTimeMillis())) }
                                } else {
                                    logEvent("mcp_call", activeAgent.name, "${server.name}/${a.optString("tool")}", runId, thread.id)
                                    runCatching { db.mcpDao().upsert(server.copy(connectionStatus = "CONNECTED", lastError = null, lastCheckedAt = System.currentTimeMillis())) }
                                }
                                out
                            }
                        }
                        "app_action" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val act = a.optString("action")
                            if (!activeAgent.isLeader) {
                                JSONObject().put("success", false)
                                    .put("error", "app_action is Leader-only").toString()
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
                        "blackboard_post" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val e = BlackboardEntryEntity(id = "bb-" + UUID.randomUUID().toString().take(8), runId = runId,
                                author = activeAgent.name, title = a.optString("title"), content = a.optString("content"),
                                createdAt = System.currentTimeMillis())
                            db.blackboardDao().upsert(e)
                            logEvent("blackboard_post", activeAgent.name, e.title.ifBlank { e.content.take(80) }, runId, thread.id)
                            JSONObject().put("success", true).put("id", e.id).toString()
                        }
                        "blackboard_read" -> {
                            val arr = org.json.JSONArray(db.blackboardDao().recent().map {
                                JSONObject().put("id", it.id).put("author", it.author).put("title", it.title).put("content", it.content).put("version", it.version) })
                            JSONObject().put("success", true).put("entries", arr).toString()
                        }
                        "peer_message" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val m = PeerMessageEntity(id = "pm-" + UUID.randomUUID().toString().take(8), runId = runId,
                                fromAgent = activeAgent.name, toAgent = a.optString("to"), content = a.optString("content"),
                                createdAt = System.currentTimeMillis())
                            db.peerMessageDao().upsert(m)
                            logEvent("peer_message", activeAgent.name, "to ${m.toAgent}: ${m.content.take(80)}", runId, thread.id)
                            JSONObject().put("success", true).put("id", m.id).put("delivered", true).toString()
                        }
                        "artifact_list" -> {
                            val arr = org.json.JSONArray(db.artifactDao().getRecent().map { JSONObject(AgentRuntime.artifactJson(it)) })
                            JSONObject().put("success", true).put("artifacts", arr).toString()
                        }
                        "artifact_get" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val art = db.artifactDao().getById(a.optString("artifact_id").trim())
                            if (art == null) JSONObject().put("success", false).put("error", "artifact not found").toString()
                            else JSONObject(AgentRuntime.artifactJson(art)).put("success", true).put("content", art.content).toString()
                        }
                        "artifact_fork" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val src = db.artifactDao().getById(a.optString("artifact_id").trim())
                            if (src == null) JSONObject().put("success", false).put("error", "artifact not found").toString()
                            else {
                                val content = if (a.has("content")) a.optString("content") else src.content
                                val fork = src.copy(id = "art-" + UUID.randomUUID().toString().take(8),
                                    version = src.version + 1, parentId = src.id,
                                    bundleId = src.bundleId.ifBlank { src.id }, author = activeAgent.name,
                                    runId = runId, content = content, contentHash = ArchCore.sha256(content),
                                    createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis())
                                db.artifactDao().upsert(fork)
                                logEvent("artifact_fork", activeAgent.name, "${src.id} -> ${fork.id} v${fork.version}", runId, thread.id)
                                JSONObject(AgentRuntime.artifactJson(fork)).put("success", true).toString()
                            }
                        }
                        "artifact_diff" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val x = db.artifactDao().getById(a.optString("a").trim())
                            val y = db.artifactDao().getById(a.optString("b").trim())
                            if (x == null || y == null) JSONObject().put("success", false).put("error", "artifact not found").toString()
                            else JSONObject().put("success", true).put("diff", ArchCore.lineDiff(x.content, y.content)).toString()
                        }
                        "capacity_info" -> JSONObject().put("success", true)
                            .put("slots", ArchCore.capacitySlots(Runtime.getRuntime().availableProcessors(), 256))
                            .put("cores", Runtime.getRuntime().availableProcessors())
                            .put("priority", AgentRuntime.runPriority).put("guardMode", AgentRuntime.guardMode)
                            .put("checkerMode", AgentRuntime.checkerMode)
                            .put("tokenLimit", "none").put("maxAgents", "none - capacity waves")
                            .put("eventSeq", db.eventLogDao().maxSeq() ?: 0).toString()
                        "workspace_info", "workspace_project", "workspace_exec", "workspace_files", "workspace_git" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val out = handleWorkspaceTool(toolReq.name.trim().lowercase(), a)
                            logEvent(toolReq.name.trim().lowercase(), activeAgent.name,
                                if (out.contains("\"success\":true") || out.contains("\"success\": true")) "ok" else "error",
                                runId, thread.id)
                            out
                        }
                        "guard_set" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            if (a.has("mode")) AgentRuntime.guardMode = if (a.optString("mode").equals("pause", true)) "pause" else "warn"
                            if (a.has("checker")) AgentRuntime.checkerMode = if (a.optString("checker").equals("enforce", true)) "enforce" else "advisory"
                            logEvent("guard_set", activeAgent.name, "guard=${AgentRuntime.guardMode} checker=${AgentRuntime.checkerMode}", runId, thread.id)
                            JSONObject().put("success", true).put("guardMode", AgentRuntime.guardMode).put("checkerMode", AgentRuntime.checkerMode).toString()
                        }
                        "tool_scope_set" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val target = PipelinePlanner.resolveOwnerAgent(a.optString("employee"), db.agentDao().getAll().filter { !it.isLeader })
                            if (target == null) JSONObject().put("success", false).put("error", "Employee not found").toString()
                            else {
                                db.agentDao().upsert(target.copy(toolScope = a.optString("scope"), configVersion = target.configVersion + 1))
                                logEvent("tool_scope_set", activeAgent.name, "${target.name}: ${a.optString("scope")}", runId, thread.id)
                                JSONObject().put("success", true).put("employee", target.name).put("scope", a.optString("scope")).toString()
                            }
                        }
                        "run_fork" -> {
                            val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                            val forkThread = createNewThread(activeAgent.id, a.optString("title").ifBlank { thread.title + " (fork)" })
                            db.chatDao().getMessages(thread.id).forEach { m ->
                                db.chatDao().insertMessage(m.copy(id = UUID.randomUUID().toString(), threadId = forkThread.id))
                            }
                            logEvent("run_fork", activeAgent.name, "${thread.id} -> ${forkThread.id}", runId, thread.id)
                            JSONObject().put("success", true).put("forkThreadId", forkThread.id).put("parentThreadId", thread.id).toString()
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

        trace(activeAgent.name, "run_finish", "completed", delegationSummary ?: "", totalPromptTok + totalCompletionTok)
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
            append(AgentRuntime.employeeManifest(resolved, leaderName, workspaceState()))
            append("\nTask assignment: Leader $leaderName. Result returns as an internal artifact.")
            append("\nOutput facts: diagrams/charts/tables/code are shown in the in-chat output window via draw_diagram/draw_chart/show_output. When the user asks to draw/make/show a diagram, flowchart or architecture map - including misspellings like 'dia gram', 'diagramm' or 'digram' - draw_diagram with node/edge content renders the diagram window. Mermaid, ASCII or arrow-chain text (A \u2192 B \u2192 C) in chat does not render as a diagram, and saying 'rendered in the output window' without calling the tool shows nothing. The window is only a viewpoint - draw freely at full scale, any size, user pans/zooms 10-1000%.\nWeb page function: when the user asks to create/make/build a web page, website, landing page, React page or UI page, show_output with kind=html and content as one complete self-contained HTML file (inline CSS and JS), or kind=react with the full component, renders the real page in a preview card with Preview/Code icon toggle. Code text in chat alone renders as a code card. Page design is independent of this app: its colours, layout and style belong to the page topic, separate from the app interface.")
        }

        suspend fun invoke(turns: List<SimpleChatTurn>, withTools: Boolean = true): ChatCompletionResult {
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
                client.sendChatCompletion(resolved, turns, tools = if (withTools) workspaceTools() else emptyList())
            }
        }

        val empTurns = mutableListOf(
            SimpleChatTurn("system", sysPrompt),
            SimpleChatTurn("user", taskText)
        )
        var initialRes = invoke(empTurns)
        var totalPrompt = initialRes.promptTokens
        var totalCompletion = initialRes.completionTokens
        var totalLatency = initialRes.latencyMs
        // Workspace tool loop (direct API path; chatbot bridge has no tools).
        while (!useChatbot && initialRes.success) {
            val native = initialRes.toolCalls.filter { it.name.trim().lowercase().startsWith("workspace_") }
            val textTool = if (native.isEmpty())
                extractTextToolCall(initialRes.content)?.takeIf { it.name.trim().lowercase().startsWith("workspace_") }
            else null
            val pending = if (native.isNotEmpty()) native else listOfNotNull(textTool)
            if (pending.isEmpty()) break
            if (native.isNotEmpty()) empTurns.add(SimpleChatTurn("assistant", initialRes.content, toolCalls = native))
            else empTurns.add(SimpleChatTurn("assistant", initialRes.content))
            for (toolReq in pending) {
                val a = runCatching { JSONObject(toolReq.argumentsJson) }.getOrNull() ?: JSONObject()
                val out = handleWorkspaceTool(toolReq.name.trim().lowercase(), a)
                logEvent(toolReq.name.trim().lowercase(), resolved.name,
                    if (out.contains("\"success\":true")) "ok" else "error")
                if (native.isNotEmpty()) empTurns.add(SimpleChatTurn("tool", out, toolCallId = toolReq.id, toolName = toolReq.name))
                else empTurns.add(SimpleChatTurn("user", "Tool '${toolReq.name}' output:\n$out"))
            }
            val next = invoke(empTurns)
            totalPrompt += next.promptTokens
            totalCompletion += next.completionTokens
            totalLatency += next.latencyMs
            initialRes = next
        }
        var selfRetryCount = 0
        var finalRes = initialRes

        // Employee decides self-fix if draft succeeds (HTTP 200) yet has obvious incomplete/placeholder markers; NEVER retries provider errors
        if (initialRes.success && (initialRes.content.isBlank() || Regex("\\b(TODO|TBD|PLACEHOLDER)\\b", RegexOption.IGNORE_CASE).containsMatchIn(initialRes.content))) {
            selfRetryCount = 1
            val fixRes = invoke(
                withTools = false,
                turns = listOf(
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
        runCatching { db.artifactDao().clearAll() }
        runCatching { db.runTraceDao().clearAll() }
        sharedContextCache.clear()
        db.agentDao().clearAll()
        db.agentDao().upsertAll(AppDatabase.defaultAgentSeeds())
        prefs.clearSelections()
        prefs.setWorkspaceConfig("", "")
    }
}
