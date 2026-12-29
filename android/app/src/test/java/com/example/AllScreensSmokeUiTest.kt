package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.example.data.local.AppDatabase
import com.example.data.local.McpServerEntity
import com.example.data.local.ModelEntryEntity
import com.example.ui.screens.AgentSettingsScreen
import com.example.ui.screens.EmployeesScreen
import com.example.ui.screens.GuideScreen
import com.example.ui.screens.McpScreen
import com.example.ui.screens.MonitorScreen
import com.example.ui.theme.MultiAgentTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w354dp-h780dp-xhdpi")
class AllScreensSmokeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun employeesScreen_rendersWebDesign1Layout() {
        val agents = AppDatabase.defaultAgentSeeds()
        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    EmployeesScreen(
                        agents = agents,
                        testingAgentIds = emptySet(),
                        isTestingAll = false,
                        onOpenDrawer = {},
                        onOpenCall = {},
                        onTestAll = {},
                        onTestAgent = {},
                        onOpenAgentSettings = {},
                        onOpenAgentChat = {},
                        onSaveChatbotLink = { _, _ -> },
                        onAddEmployee = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Employees").assertIsDisplayed()
        composeRule.onNodeWithTag("top_menu_button").assertIsDisplayed()
        composeRule.onNodeWithTag("employees_test_all_button").assertIsDisplayed()
        composeRule.onNodeWithTag("agent_settings_btn_main-agent").assertIsDisplayed()
        composeRule.onNodeWithText("Main Agent").assertIsDisplayed()
        composeRule.onNodeWithTag("top_call_button").assertIsDisplayed()
    }

    @Test
    fun monitorScreen_rendersPipelineAndKpiTiles() {
        val agents = AppDatabase.defaultAgentSeeds()
        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    MonitorScreen(
                        agents = agents,
                        allModels = emptyList(),
                        allMessages = emptyList(),
                        telemetry = emptyList(),
                        onOpenDrawer = {},
                        onOpenCall = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Monitor").assertIsDisplayed()
        composeRule.onNodeWithText("Main").assertIsDisplayed()
    }

    @Test
    fun mcpScreen_rendersWithConnectorAndToolChips() {
        val servers = listOf(
            McpServerEntity(
                id = "srv-1",
                name = "Docs MCP",
                transport = "SSE",
                serverUrl = "https://mcp.example.com/sse",
                isEnabled = true,
                connectionStatus = "CONNECTED",
                discoveredToolsCount = 2,
                discoveredToolsPreview = "search_docs, read_page"
            )
        )
        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    McpScreen(
                        servers = servers,
                        testingMcpIds = emptySet(),
                        isInsecureUrl = { false },
                        onOpenDrawer = {},
                        onOpenCall = {},
                        onAddServer = {},
                        onImportJson = { _, _ -> },
                        onConnectBoard = { _, _ -> },
                        onToggleEnabled = { _, _ -> },
                        onTestServer = {},
                        onDeleteServer = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("MCP").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Docs MCP").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun guideScreen_rendersNumberedStepsCard() {
        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    GuideScreen(onOpenDrawer = {}, onOpenCall = {})
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Guide").assertIsDisplayed()
        composeRule.onNodeWithText("Endpoint setup").assertIsDisplayed()
        composeRule.onNodeWithText("1").assertIsDisplayed()
    }

    @Test
    fun agentSettingsScreen_rendersTestedModelGroupsAndHighlights() {
        val mainAgent = AppDatabase.defaultAgentSeeds().first().copy(
            apiKey = "sk-test",
            selectedModel = "gpt-4o"
        )
        val models = listOf(
            ModelEntryEntity(
                agentId = mainAgent.id,
                modelId = "gpt-4o",
                category = "Best overall",
                description = "Flagship coding & reasoning",
                supportsVision = true,
                testStatus = "WORKING",
                latencyMs = 420L
            ),
            ModelEntryEntity(
                agentId = mainAgent.id,
                modelId = "gpt-4o-mini",
                category = "Light & cheap",
                description = "Fast small model",
                testStatus = "FAILED",
                errorCode = "401"
            )
        )
        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    AgentSettingsScreen(
                        agent = mainAgent,
                        models = models,
                        isFetchingModels = false,
                        isBatchTesting = false,
                        batchElapsedSeconds = 0,
                        isInsecureUrl = { false },
                        onBack = {},
                        onOpenCall = {},
                        onRefreshModels = {},
                        onStartOrStopBatchTest = { _, _ -> },
                        onSave = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_cancel_button").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_save_button").assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Best overall"))
        composeRule.onNodeWithText("Best overall").assertIsDisplayed()
        composeRule.onNodeWithText("Best overall").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("gpt-4o").fetchSemanticsNodes().isNotEmpty())
    }
}
