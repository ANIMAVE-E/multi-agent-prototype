package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.local.AgentEntity
import com.example.data.local.AppDatabase
import com.example.data.local.AppPreferences
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatThreadEntity
import com.example.data.local.McpServerEntity
import com.example.data.local.ModelEntryEntity
import com.example.data.local.PipelineRunEntity
import com.example.data.local.TelemetryEventEntity
import com.example.data.local.EventLogEntity
import com.example.data.network.ApkDownloadResult
import com.example.data.network.AppUpdateInfo
import com.example.data.network.AppUpdateManager
import com.example.data.network.UpdateCheckResult
import com.example.data.repository.MultiAgentRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.UUID

sealed class AppUpdateUiState {
    data object Idle : AppUpdateUiState()
    data object Checking : AppUpdateUiState()
    data class UpToDate(val versionName: String, val versionCode: Int) : AppUpdateUiState()
    data class Available(val info: AppUpdateInfo) : AppUpdateUiState()
    data class Downloading(
        val info: AppUpdateInfo,
        val bytesDownloaded: Long,
        val totalBytes: Long
    ) : AppUpdateUiState() {
        val progressFraction: Float?
            get() = if (totalBytes > 0L) {
                (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            }
    }
    data class ReadyToInstall(
        val info: AppUpdateInfo,
        val apkFilePath: String,
        val waitingForInstallPermission: Boolean = false
    ) : AppUpdateUiState()
    data class Error(val message: String, val info: AppUpdateInfo? = null) : AppUpdateUiState()
}

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(application: Application) : AndroidViewModel(application) {
    val repo = MultiAgentRepository(
        db = AppDatabase.getInstance(application),
        prefs = AppPreferences(application)
    )
    private val updateManager = AppUpdateManager()

    val isDarkTheme: StateFlow<Boolean> = repo.isDarkTheme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val agents: StateFlow<List<AgentEntity>> = repo.agents
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allModels: StateFlow<List<ModelEntryEntity>> = repo.allModels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val threads: StateFlow<List<ChatThreadEntity>> = repo.threads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allMessages: StateFlow<List<ChatMessageEntity>> = repo.allMessages
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val telemetry: StateFlow<List<TelemetryEventEntity>> = repo.telemetry
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mcpServers: StateFlow<List<McpServerEntity>> = repo.mcpServers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val pendingAppAction: StateFlow<String?> = repo.pendingAppAction
    fun consumeAppAction() { repo.pendingAppAction.value = null }

    val pipelineRuns: StateFlow<List<PipelineRunEntity>> = repo.pipelineRuns
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val eventLog: StateFlow<List<EventLogEntity>> = repo.eventLog
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setIntervention(value: String) = repo.setIntervention(value)

    val workspaceUrl: StateFlow<String> = repo.workspaceUrl
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val workspaceToken: StateFlow<String> = repo.workspaceToken
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    private val _isTestingWorkspace = MutableStateFlow(false)
    val isTestingWorkspace: StateFlow<Boolean> = _isTestingWorkspace.asStateFlow()

    private val _workspaceTestResult = MutableStateFlow<String?>(null)
    val workspaceTestResult: StateFlow<String?> = _workspaceTestResult.asStateFlow()

    fun saveWorkspaceConfig(url: String, token: String) {
        viewModelScope.launch {
            repo.saveWorkspaceConfig(url, token)
            _snackbarMessage.value = "Workspace settings saved on this device."
        }
    }

    fun testWorkspaceConnection(url: String, token: String) {
        if (_isTestingWorkspace.value) return
        _isTestingWorkspace.value = true
        _workspaceTestResult.value = null
        viewModelScope.launch {
            _workspaceTestResult.value = repo.testWorkspaceConnection(url, token)
            _isTestingWorkspace.value = false
        }
    }

    val activeThreadId: StateFlow<String?> = repo.activeThreadId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val activeAgentId: StateFlow<String> = repo.activeAgentId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "main-agent")

    val currentMessages: StateFlow<List<ChatMessageEntity>> = activeThreadId
        .flatMapLatest { id ->
            if (id.isNullOrBlank()) flowOf(emptyList()) else repo.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isSendingMessage = MutableStateFlow(false)
    val isSendingMessage: StateFlow<Boolean> = _isSendingMessage.asStateFlow()

    private val _testingAgentIds = MutableStateFlow<Set<String>>(emptySet())
    val testingAgentIds: StateFlow<Set<String>> = _testingAgentIds.asStateFlow()

    private val _isTestingAllAgents = MutableStateFlow(false)
    val isTestingAllAgents: StateFlow<Boolean> = _isTestingAllAgents.asStateFlow()

    private val _isFetchingModels = MutableStateFlow(false)
    val isFetchingModels: StateFlow<Boolean> = _isFetchingModels.asStateFlow()

    private val _batchTestingAgentId = MutableStateFlow<String?>(null)
    val batchTestingAgentId: StateFlow<String?> = _batchTestingAgentId.asStateFlow()

    private val _batchElapsedSeconds = MutableStateFlow(0)
    val batchElapsedSeconds: StateFlow<Int> = _batchElapsedSeconds.asStateFlow()

    private val _testingMcpIds = MutableStateFlow<Set<String>>(emptySet())
    val testingMcpIds: StateFlow<Set<String>> = _testingMcpIds.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _updateUiState = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
    val updateUiState: StateFlow<AppUpdateUiState> = _updateUiState.asStateFlow()

    private val _showUpdateDialog = MutableStateFlow(false)
    val showUpdateDialog: StateFlow<Boolean> = _showUpdateDialog.asStateFlow()

    private var batchTestJob: Job? = null
    private var batchTimerJob: Job? = null
    private var updateDownloadJob: Job? = null

    init {
        viewModelScope.launch {
            repo.ensureSeeded()
        }
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun postMessage(text: String) {
        _snackbarMessage.value = text
    }

    fun toggleTheme() {
        viewModelScope.launch {
            repo.setDarkTheme(!isDarkTheme.value)
        }
    }

    fun startNewChat(targetAgentId: String = "main-agent") {
        viewModelScope.launch {
            repo.createNewThread(targetAgentId)
        }
    }

    fun selectThread(thread: ChatThreadEntity) {
        viewModelScope.launch {
            repo.setActiveThreadId(thread.id)
            repo.setActiveAgentId(thread.targetAgentId)
        }
    }

    fun deleteThread(threadId: String) {
        viewModelScope.launch {
            repo.deleteThread(threadId)
            if (activeThreadId.value == threadId) {
                repo.setActiveThreadId(null)
            }
        }
    }

    fun selectActiveAgent(agentId: String) {
        viewModelScope.launch {
            repo.setActiveAgentId(agentId)
        }
    }

    fun openChatWithAgent(agentId: String) {
        viewModelScope.launch {
            val existing = threads.value.firstOrNull { it.targetAgentId == agentId }
            if (existing != null) {
                repo.setActiveThreadId(existing.id)
                repo.setActiveAgentId(agentId)
            } else {
                val agentName = agents.value.firstOrNull { it.id == agentId }?.name ?: "Agent"
                repo.createNewThread(agentId, "$agentName chat")
            }
        }
    }

    fun sendChatMessage(
        text: String,
        attachmentName: String? = null,
        attachmentMimeType: String? = null
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachmentName.isNullOrBlank()) return
        // Parallel chats: a run in one chat does not block another.
        // Same-chat message while running = steer (stop/cancel words stop it).
        if (_isSendingMessage.value) {
            val low = trimmed.lowercase()
            if (low in listOf("stop", "cancel", "ruko", "band karo")) { stopCurrentRun(); return }
            repo.setIntervention("steer:$trimmed"); _snackbarMessage.value = "Steering current run…"; return
        }

        sendJob = viewModelScope.launch {
            _isSendingMessage.value = true
            var resolvedThreadId: String? = null
            var resolvedAgent: AgentEntity? = null
            try {
                val agent = agents.value.firstOrNull { it.id == activeAgentId.value }
                    ?: agents.value.firstOrNull()
                if (agent == null) {
                    _snackbarMessage.value = "No agent available."
                    return@launch
                }
                resolvedAgent = agent
                val currentThread = threads.value.firstOrNull { it.id == activeThreadId.value }
                    ?: repo.createNewThread(agent.id, trimmed.take(36).ifBlank { "New chat" })
                resolvedThreadId = currentThread.id

                repo.sendMessageWithDelegation(
                    thread = currentThread,
                    activeAgent = agent,
                    allAgents = agents.value,
                    promptText = trimmed.ifBlank { "Inspect attached file: $attachmentName" },
                    attachmentName = attachmentName,
                    attachmentMimeType = attachmentMimeType
                )
            } catch (t: Throwable) {
                val errText = t.message?.take(180)?.ifBlank { null } ?: "Request failed or timed out."
                if (resolvedThreadId != null) {
                    runCatching { repo.recordErrorMessage(resolvedThreadId, resolvedAgent, errText) }
                } else {
                    _snackbarMessage.value = errText
                }
            } finally {
                _isSendingMessage.value = false
            }
        }
    }

    private var sendJob: Job? = null
    fun stopCurrentRun() {
        repo.setIntervention("cancel")
        sendJob?.cancel()
        _isSendingMessage.value = false
        _snackbarMessage.value = "Stopped."
    }
    fun steerCurrentRun(text: String) { repo.setIntervention("steer:$text") }

    fun testAgent(agent: AgentEntity) {
        if (_testingAgentIds.value.contains(agent.id)) return
        viewModelScope.launch {
            _testingAgentIds.value = _testingAgentIds.value + agent.id
            try {
                val res = repo.pingAndRecordAgent(agent)
                _snackbarMessage.value = if (res.success) {
                    "${agent.name}: Passed · ${formatLatency(res.latencyMs)}"
                } else {
                    "${agent.name}: ${res.error ?: "Failed"}"
                }
            } finally {
                _testingAgentIds.value = _testingAgentIds.value - agent.id
            }
        }
    }

    fun testAllAgents() {
        if (_isTestingAllAgents.value) return
        viewModelScope.launch {
            _isTestingAllAgents.value = true
            val all = agents.value
            _testingAgentIds.value = all.map { it.id }.toSet()
            try {
                val sem = Semaphore(3)
                var passed = 0
                all.map { agent ->
                    async {
                        sem.withPermit {
                            val res = repo.pingAndRecordAgent(agent)
                            if (res.success) passed++
                            _testingAgentIds.value = _testingAgentIds.value - agent.id
                        }
                    }
                }.awaitAll()
                _snackbarMessage.value = "Tested ${all.size} agents · $passed passed"
            } finally {
                _testingAgentIds.value = emptySet()
                _isTestingAllAgents.value = false
            }
        }
    }

    fun saveChatbotLink(agent: AgentEntity, rawUrl: String) {
        viewModelScope.launch {
            val res = repo.verifyChatbotLink(agent, rawUrl)
            _snackbarMessage.value = if (res.success) {
                "Chatbot link verified (${formatLatency(res.latencyMs)})"
            } else {
                "Link saved, check failed: ${res.error ?: "unreachable"}"
            }
        }
    }

    fun addEmployee(name: String) {
        viewModelScope.launch {
            val created = repo.addEmployee(name)
            _snackbarMessage.value = "Added ${created.name}"
        }
    }

    fun deleteEmployee(agentId: String) {
        viewModelScope.launch {
            val deleted = repo.deleteAgent(agentId)
            if (deleted) {
                if (activeAgentId.value == agentId) {
                    repo.setActiveAgentId("main-agent")
                }
                _snackbarMessage.value = "Employee removed"
            } else {
                _snackbarMessage.value = "Main Agent cannot be deleted"
            }
        }
    }

    fun selectEffortForAgent(agentId: String, effort: String) {
        viewModelScope.launch { repo.selectEffortForAgent(agentId, effort) }
    }

    fun selectModelForAgent(agentId: String, modelId: String) {
        viewModelScope.launch {
            repo.selectModelForAgent(agentId, modelId)
        }
    }

    fun addManualModel(agentId: String, modelId: String) {
        val clean = modelId.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            repo.addManualModel(agentId, clean, pinInPicker = true)
            _snackbarMessage.value = "Added $clean to picker"
        }
    }

    fun toggleModelPinned(agentId: String, modelId: String, pinned: Boolean) {
        viewModelScope.launch {
            repo.toggleModelPinned(agentId, modelId, pinned)
        }
    }

    fun selectAgentModel(agent: AgentEntity, modelId: String, effort: String? = null) {
        viewModelScope.launch { repo.selectAgentModel(agent, modelId, effort) }
    }

    fun toggleModelInPicker(entry: ModelEntryEntity) {
        viewModelScope.launch { repo.toggleModelInPicker(entry) }
    }

    fun persistAgentDraft(agent: AgentEntity) {
        viewModelScope.launch { repo.saveAgent(agent) }
    }

    fun saveAgentConfig(agent: AgentEntity) {
        viewModelScope.launch {
            repo.saveAgent(agent)
            _snackbarMessage.value = "Saved ${agent.name}"
        }
    }

    fun refreshModelsForAgent(draftAgent: AgentEntity, onDone: ((String) -> Unit)? = null) {
        if (_isFetchingModels.value) return
        viewModelScope.launch {
            _isFetchingModels.value = true
            try {
                repo.saveAgent(draftAgent)
                val res = repo.fetchAndStoreModels(draftAgent)
                val msg = when {
                    res.error != null -> "Model load failed: ${res.error}"
                    res.models.isEmpty() -> "Endpoint returned 0 models."
                    else -> "Loaded ${res.models.size} models (${formatLatency(res.latencyMs)})"
                }
                _snackbarMessage.value = msg
                onDone?.invoke(msg)
            } finally {
                _isFetchingModels.value = false
            }
        }
    }

    fun startOrStopBatchModelTest(draftAgent: AgentEntity, models: List<ModelEntryEntity>) {
        if (_batchTestingAgentId.value != null) {
            stopBatchModelTest()
            return
        }
        if (models.isEmpty()) {
            _snackbarMessage.value = "Load models first before testing."
            return
        }
        batchTestJob = viewModelScope.launch {
            repo.saveAgent(draftAgent)
            _batchTestingAgentId.value = draftAgent.id
            _batchElapsedSeconds.value = 0
            batchTimerJob?.cancel()
            batchTimerJob = launch {
                while (true) {
                    delay(1000L)
                    _batchElapsedSeconds.value += 1
                }
            }
            try {
                val semaphore = Semaphore(6)
                models.map { entry ->
                    async {
                        semaphore.withPermit {
                            repo.pingAndRecordModelEntry(draftAgent, entry)
                        }
                    }
                }.awaitAll()
                _snackbarMessage.value = "Finished testing ${models.size} models"
            } finally {
                batchTimerJob?.cancel()
                _batchTestingAgentId.value = null
            }
        }
    }

    fun stopBatchModelTest() {
        batchTestJob?.cancel()
        batchTimerJob?.cancel()
        _batchTestingAgentId.value = null
    }

    fun addMcpServer(server: McpServerEntity) {
        viewModelScope.launch {
            repo.saveMcpServer(server)
            _snackbarMessage.value = "Added MCP server: ${server.name}"
        }
    }

    fun toggleMcpEnabled(server: McpServerEntity, enabled: Boolean) {
        viewModelScope.launch {
            repo.saveMcpServer(server.copy(isEnabled = enabled))
        }
    }

    fun testMcpServer(server: McpServerEntity) {
        if (_testingMcpIds.value.contains(server.id)) return
        viewModelScope.launch {
            _testingMcpIds.value = _testingMcpIds.value + server.id
            try {
                val res = repo.testAndRecordMcpServer(server)
                _snackbarMessage.value = if (res.success) {
                    "${server.name}: Connected · ${res.toolsCount} tools"
                } else {
                    "${server.name}: ${res.error ?: "Failed"}"
                }
            } finally {
                _testingMcpIds.value = _testingMcpIds.value - server.id
            }
        }
    }

    fun deleteMcpServer(id: String) {
        viewModelScope.launch {
            repo.deleteMcpServer(id)
            _snackbarMessage.value = "MCP server removed"
        }
    }

    fun importMcpJson(rawJson: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            val parsed = repo.parseMcpJson(rawJson)
            if (parsed.error != null) {
                _snackbarMessage.value = parsed.error
                return@launch
            }
            repo.saveMcpServers(parsed.servers)
            _snackbarMessage.value = "Imported ${parsed.servers.size} MCP server(s)"
            onSuccess()
        }
    }

    fun connectStudyLabBoard(link: String, surface: String) {
        val trimmed = link.trim()
        if (trimmed.isEmpty()) {
            _snackbarMessage.value = "Paste a board connect link first."
            return
        }
        val server = McpServerEntity(
            id = "study-lab-board",
            name = "Study Lab Board",
            transport = "STREAMABLE_HTTP",
            serverUrl = trimmed,
            isBoardConnector = true,
            boardSurface = surface
        )
        viewModelScope.launch {
            repo.saveMcpServer(server)
            val res = repo.testAndRecordMcpServer(server)
            _snackbarMessage.value = if (res.success) {
                "Study Lab Board connected"
            } else {
                "Board link saved (check failed: ${res.error ?: "unreachable"})"
            }
        }
    }

    fun clearSavedData() {
        stopBatchModelTest()
        viewModelScope.launch {
            repo.clearAllSavedData()
            _snackbarMessage.value = "All saved data cleared"
        }
    }

    fun checkForUpdates() {
        val current = _updateUiState.value
        if (current is AppUpdateUiState.Checking || current is AppUpdateUiState.Downloading) return

        viewModelScope.launch {
            _updateUiState.value = AppUpdateUiState.Checking
            when (val res = updateManager.checkForUpdates(BuildConfig.VERSION_CODE)) {
                is UpdateCheckResult.Available -> {
                    _updateUiState.value = AppUpdateUiState.Available(res.info)
                    _showUpdateDialog.value = true
                }
                is UpdateCheckResult.UpToDate -> {
                    _updateUiState.value = AppUpdateUiState.UpToDate(
                        versionName = BuildConfig.VERSION_NAME,
                        versionCode = BuildConfig.VERSION_CODE
                    )
                }
                is UpdateCheckResult.Error -> {
                    _updateUiState.value = AppUpdateUiState.Error(message = res.message)
                }
            }
        }
    }

    fun downloadAvailableUpdate() {
        val info = when (val state = _updateUiState.value) {
            is AppUpdateUiState.Available -> state.info
            is AppUpdateUiState.Error -> state.info
            else -> null
        } ?: return

        if (updateDownloadJob?.isActive == true) return
        _showUpdateDialog.value = true

        updateDownloadJob = viewModelScope.launch {
            _updateUiState.value = AppUpdateUiState.Downloading(
                info = info,
                bytesDownloaded = 0L,
                totalBytes = -1L
            )
            val result = updateManager.downloadApk(
                apkUrl = info.directApkUrl,
                cacheDir = getApplication<Application>().cacheDir
            ) { bytesRead, totalBytes ->
                _updateUiState.value = AppUpdateUiState.Downloading(
                    info = info,
                    bytesDownloaded = bytesRead,
                    totalBytes = totalBytes
                )
            }
            when (result) {
                is ApkDownloadResult.Success -> {
                    _updateUiState.value = AppUpdateUiState.ReadyToInstall(
                        info = info,
                        apkFilePath = result.apkFile.absolutePath,
                        waitingForInstallPermission = false
                    )
                }
                is ApkDownloadResult.Error -> {
                    _updateUiState.value = AppUpdateUiState.Error(
                        message = result.message,
                        info = info
                    )
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        val state = _updateUiState.value
        if (state is AppUpdateUiState.Downloading) {
            _updateUiState.value = AppUpdateUiState.Available(state.info)
        }
        _showUpdateDialog.value = false
    }

    fun openUpdateDialog() {
        _showUpdateDialog.value = true
    }

    fun dismissUpdateDialog() {
        if (_updateUiState.value is AppUpdateUiState.Downloading) {
            cancelUpdateDownload()
        } else {
            _showUpdateDialog.value = false
        }
    }

    fun setWaitingForInstallPermission(waiting: Boolean) {
        val state = _updateUiState.value
        if (state is AppUpdateUiState.ReadyToInstall) {
            _updateUiState.value = state.copy(waitingForInstallPermission = waiting)
        }
    }

    fun onInstallerError(message: String) {
        val state = _updateUiState.value
        val info = (state as? AppUpdateUiState.ReadyToInstall)?.info
        _updateUiState.value = AppUpdateUiState.Error(message = message, info = info)
    }

    fun isInsecureHttpUrl(url: String): Boolean = repo.client.isInsecureRemoteHttp(url)

    companion object {
        fun formatLatency(ms: Long?): String {
            if (ms == null || ms <= 0L) return "—"
            return if (ms < 1000L) "${ms}ms" else String.format("%.1fs", ms / 1000.0)
        }

        fun formatCompactTokens(tokens: Int): String = when {
            tokens >= 1_000_000 -> String.format("%.1fM", tokens / 1_000_000.0)
            tokens >= 1_000 -> String.format("%.1fk", tokens / 1_000.0)
            else -> tokens.toString()
        }
    }
}
