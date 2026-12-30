package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.AppViewModel
import com.example.ui.components.AppUpdateDialog
import com.example.ui.components.DrawerDestination
import com.example.ui.components.MultiAgentDrawerContent
import com.example.ui.components.VoiceSessionSheet
import com.example.ui.screens.AgentSettingsScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.EmployeesScreen
import com.example.ui.screens.GuideScreen
import com.example.ui.screens.McpScreen
import com.example.ui.screens.MonitorScreen
import com.example.ui.screens.VmScreen
import com.example.ui.theme.MultiAgentTheme
import com.example.ui.theme.MultiAgentThemeTokens
import kotlinx.coroutines.launch

private const val ROUTE_AGENT_SETTINGS = "agent_settings/{agentId}"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: AppViewModel = viewModel()
            val isDarkTheme by vm.isDarkTheme.collectAsStateWithLifecycle()

            MultiAgentTheme(darkTheme = isDarkTheme) {
                MultiAgentRootApp(vm = vm, isDarkTheme = isDarkTheme)
            }
        }
    }
}

@Composable
private fun MultiAgentRootApp(
    vm: AppViewModel,
    isDarkTheme: Boolean
) {
    val navController = rememberNavController()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val agents by vm.agents.collectAsStateWithLifecycle()
    val allModels by vm.allModels.collectAsStateWithLifecycle()
    val threads by vm.threads.collectAsStateWithLifecycle()
    val allMessages by vm.allMessages.collectAsStateWithLifecycle()
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val mcpServers by vm.mcpServers.collectAsStateWithLifecycle()
    val pipelineRuns by vm.pipelineRuns.collectAsStateWithLifecycle()
    val eventLog by vm.eventLog.collectAsStateWithLifecycle()
    val activeThreadId by vm.activeThreadId.collectAsStateWithLifecycle()
    val activeAgentId by vm.activeAgentId.collectAsStateWithLifecycle()
    val currentMessages by vm.currentMessages.collectAsStateWithLifecycle()
    val workspaceUrl by vm.workspaceUrl.collectAsStateWithLifecycle()
    val workspaceToken by vm.workspaceToken.collectAsStateWithLifecycle()
    val isTestingWorkspace by vm.isTestingWorkspace.collectAsStateWithLifecycle()
    val workspaceTestResult by vm.workspaceTestResult.collectAsStateWithLifecycle()

    val isSending by vm.isSendingMessage.collectAsStateWithLifecycle()
    val testingAgentIds by vm.testingAgentIds.collectAsStateWithLifecycle()
    val isTestingAll by vm.isTestingAllAgents.collectAsStateWithLifecycle()
    val isFetchingModels by vm.isFetchingModels.collectAsStateWithLifecycle()
    val batchTestingAgentId by vm.batchTestingAgentId.collectAsStateWithLifecycle()
    val batchElapsedSeconds by vm.batchElapsedSeconds.collectAsStateWithLifecycle()
    val testingMcpIds by vm.testingMcpIds.collectAsStateWithLifecycle()
    val snackbarMessage by vm.snackbarMessage.collectAsStateWithLifecycle()
    val updateUiState by vm.updateUiState.collectAsStateWithLifecycle()
    val showUpdateDialog by vm.showUpdateDialog.collectAsStateWithLifecycle()

    var showVoiceSheet by remember { mutableStateOf(false) }
    var showClearDataDialog by remember { mutableStateOf(false) }
    var chatPrefillText by remember { mutableStateOf<String?>(null) }

    val pendingAppAction by vm.pendingAppAction.collectAsStateWithLifecycle()
    LaunchedEffect(pendingAppAction) {
        val act = pendingAppAction ?: return@LaunchedEffect
        vm.consumeAppAction()
        when {
            act.startsWith("open_section:") -> {
                val route = when (act.removePrefix("open_section:")) {
                    "employees" -> DrawerDestination.EMPLOYEES.route
                    "monitor" -> DrawerDestination.MONITOR.route
                    "mcp" -> DrawerDestination.MCP.route
                    "guide" -> DrawerDestination.GUIDE.route
                    else -> DrawerDestination.CHAT.route
                }
                navController.navigate(route) { popUpTo(DrawerDestination.CHAT.route) { saveState = true }; launchSingleTop = true; restoreState = true }
            }
            act.startsWith("open_settings:") -> navController.navigate("agent_settings/" + act.removePrefix("open_settings:"))
        }
    }
    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            vm.consumeSnackbar()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: DrawerDestination.CHAT.route
    val isSettingsRoute = currentRoute.startsWith("agent_settings")
    val activeAgent = remember(agents, activeAgentId) {
        agents.firstOrNull { it.id == activeAgentId } ?: agents.firstOrNull()
    }

    val openDrawer: () -> Unit = { scope.launch { drawerState.open() } }
    val navigateTopLevel: (String) -> Unit = { route ->
        scope.launch { drawerState.close() }
        navController.navigate(route) {
            popUpTo(DrawerDestination.CHAT.route) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !isSettingsRoute,
        scrimColor = if (isDarkTheme) {
            androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.82f)
        } else {
            androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.52f)
        },
        drawerContent = {
            MultiAgentDrawerContent(
                currentRoute = currentRoute,
                threads = threads,
                activeThreadId = activeThreadId,
                isDarkTheme = isDarkTheme,
                onNavigate = { dest -> navigateTopLevel(dest.route) },
                onNewChat = {
                    vm.startNewChat("main-agent")
                    navigateTopLevel(DrawerDestination.CHAT.route)
                },
                onSelectThread = { thread ->
                    vm.selectThread(thread)
                    navigateTopLevel(DrawerDestination.CHAT.route)
                },
                onDeleteThread = { vm.deleteThread(it) },
                onToggleTheme = { vm.toggleTheme() },
                onClearDataClick = {
                    scope.launch { drawerState.close() }
                    showClearDataDialog = true
                },
                currentVersionName = BuildConfig.VERSION_NAME,
                currentVersionCode = BuildConfig.VERSION_CODE,
                updateUiState = updateUiState,
                onCheckForUpdatesClick = { vm.checkForUpdates() },
                onOpenUpdateDialog = {
                    scope.launch { drawerState.close() }
                    vm.openUpdateDialog()
                }
            )
        }
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            containerColor = MultiAgentThemeTokens.semantic.let {
                androidx.compose.material3.MaterialTheme.colorScheme.background
            }
        ) { _ ->
            Box(modifier = Modifier.fillMaxSize()) {
                NavHost(
                    navController = navController,
                    startDestination = DrawerDestination.CHAT.route
                ) {
                    composable(DrawerDestination.CHAT.route) {
                        ChatScreen(
                            agents = agents,
                            activeAgent = activeAgent,
                            allModels = allModels,
                            messages = currentMessages,
                            isSending = isSending,
                            prefillText = chatPrefillText,
                            onPrefillConsumed = { chatPrefillText = null },
                            onOpenDrawer = openDrawer,
                            onOpenCall = { showVoiceSheet = true },
                            onSelectAgent = { vm.selectActiveAgent(it) },
                            onSelectModel = { agentId, modelId -> vm.selectModelForAgent(agentId, modelId) },
                            onSelectEffort = { agentId, effort -> vm.selectEffortForAgent(agentId, effort) },
                            onOpenAgentSettings = { id -> navController.navigate("agent_settings/$id") },
                            onSendMessage = { text, name, mime -> vm.sendChatMessage(text, name, mime) },
                            onOpenGithub = { navigateTopLevel(DrawerDestination.VM.route) },
                            onStopRun = { vm.stopCurrentRun() }
                        )
                    }

                    composable(DrawerDestination.EMPLOYEES.route) {
                        EmployeesScreen(
                            agents = agents,
                            testingAgentIds = testingAgentIds,
                            isTestingAll = isTestingAll,
                            onOpenDrawer = openDrawer,
                            onOpenCall = { showVoiceSheet = true },
                            onTestAll = { vm.testAllAgents() },
                            onTestAgent = { vm.testAgent(it) },
                            onOpenAgentSettings = { id -> navController.navigate("agent_settings/$id") },
                            onOpenAgentChat = { id ->
                                vm.openChatWithAgent(id)
                                navigateTopLevel(DrawerDestination.CHAT.route)
                            },
                            onSaveChatbotLink = { agent, url -> vm.saveChatbotLink(agent, url) },
                            onDeleteEmployee = { agent -> vm.deleteEmployee(agent.id) },
                            onAddEmployee = { vm.addEmployee(it) }
                        )
                    }

                    composable(DrawerDestination.MONITOR.route) {
                        MonitorScreen(
                            agents = agents,
                            allModels = allModels,
                            allMessages = allMessages,
                            telemetry = telemetry,
                            pipelineRuns = pipelineRuns,
                            eventLog = eventLog,
                            onIntervention = { vm.setIntervention(it) },
                            onOpenDrawer = openDrawer,
                            onOpenCall = { showVoiceSheet = true }
                        )
                    }

                    composable(DrawerDestination.VM.route) {
                        VmScreen(workspaceUrl = workspaceUrl, workspaceToken = workspaceToken,
                            onOpenDrawer = openDrawer, onOpenCall = { showVoiceSheet = true })
                    }

                    composable(DrawerDestination.MCP.route) {
                        McpScreen(
                            servers = mcpServers,
                            testingMcpIds = testingMcpIds,
                            isInsecureUrl = { vm.isInsecureHttpUrl(it) },
                            onOpenDrawer = openDrawer,
                            onOpenCall = { showVoiceSheet = true },
                            onAddServer = { vm.addMcpServer(it) },
                            onImportJson = { raw, onOk -> vm.importMcpJson(raw, onOk) },
                            onConnectBoard = { link, surface -> vm.connectStudyLabBoard(link, surface) },
                            onToggleEnabled = { server, enabled -> vm.toggleMcpEnabled(server, enabled) },
                            onTestServer = { vm.testMcpServer(it) },
                            onDeleteServer = { vm.deleteMcpServer(it) }
                        )
                    }

                    composable(DrawerDestination.GUIDE.route) {
                        GuideScreen(
                            onOpenDrawer = openDrawer,
                            onOpenCall = { showVoiceSheet = true }
                        )
                    }

                    composable(
                        route = ROUTE_AGENT_SETTINGS,
                        arguments = listOf(navArgument("agentId") { type = NavType.StringType })
                    ) { entry ->
                        val agentId = entry.arguments?.getString("agentId") ?: "main-agent"
                        val target = agents.firstOrNull { it.id == agentId }
                        if (target != null) {
                            val agentModels = remember(allModels, agentId) {
                                allModels.filter { it.agentId == agentId }
                            }
                            AgentSettingsScreen(
                                agent = target,
                                models = agentModels,
                                isFetchingModels = isFetchingModels,
                                isBatchTesting = batchTestingAgentId == agentId,
                                batchElapsedSeconds = batchElapsedSeconds,
                                isInsecureUrl = { vm.isInsecureHttpUrl(it) },
                                onBack = { navController.popBackStack() },
                                onOpenCall = { showVoiceSheet = true },
                                onRefreshModels = { vm.refreshModelsForAgent(it) },
                                onAddManualModel = { id, modelId -> vm.addManualModel(id, modelId) },
                                onToggleModelPinned = { id, modelId, pinned ->
                                    vm.toggleModelPinned(id, modelId, pinned)
                                },
                                onStartOrStopBatchTest = { draft, models ->
                                    vm.startOrStopBatchModelTest(draft, models)
                                },
                                savedWorkspaceUrl = workspaceUrl,
                                savedWorkspaceToken = workspaceToken,
                                isTestingWorkspace = isTestingWorkspace,
                                workspaceTestResult = workspaceTestResult,
                                onSaveWorkspace = { url, token -> vm.saveWorkspaceConfig(url, token) },
                                onTestWorkspace = { url, token -> vm.testWorkspaceConnection(url, token) },
                                onSave = { updated ->
                                    vm.saveAgentConfig(updated)
                                    navController.popBackStack()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showVoiceSheet) {
        VoiceSessionSheet(
            activeAgentName = activeAgent?.name ?: "Main Agent",
            onDismiss = { showVoiceSheet = false },
            onUseTranscript = { text ->
                chatPrefillText = text
                navigateTopLevel(DrawerDestination.CHAT.route)
            },
            onSendTranscript = { text ->
                navigateTopLevel(DrawerDestination.CHAT.route)
                vm.sendChatMessage(text)
            }
        )
    }

    if (showUpdateDialog) {
        AppUpdateDialog(
            state = updateUiState,
            onDismiss = { vm.dismissUpdateDialog() },
            onDownload = { vm.downloadAvailableUpdate() },
            onCancelDownload = { vm.cancelUpdateDownload() },
            onWaitingForPermission = { vm.setWaitingForInstallPermission(it) },
            onInstallerError = { vm.onInstallerError(it) }
        )
    }

    if (showClearDataDialog) {
        val semantic = MultiAgentThemeTokens.semantic
        AlertDialog(
            onDismissRequest = { showClearDataDialog = false },
            shape = RoundedCornerShape(18.dp),
            tonalElevation = 0.dp,
            containerColor = semantic.cardContainer,
            titleContentColor = semantic.textPrimary,
            textContentColor = semantic.textSecondary,
            title = { Text("Clear saved data?") },
            text = {
                Text("This permanently deletes all local chats, entered API keys, MCP servers, model benchmarks, and telemetry logs on this device.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.clearSavedData()
                        showClearDataDialog = false
                    }
                ) {
                    Text("Clear", color = semantic.red)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDataDialog = false }) {
                    Text("Cancel", color = semantic.textSecondary)
                }
            }
        )
    }
}
