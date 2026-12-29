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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.example.data.local.AppDatabase
import com.example.data.local.AgentEntity
import com.example.data.local.McpServerEntity
import com.example.data.local.ModelEntryEntity
import com.example.data.network.ProviderPresets
import com.example.ui.screens.AgentSettingsScreen
import com.example.ui.screens.EmployeesScreen
import com.example.ui.screens.GuideScreen
import com.example.ui.screens.McpScreen
import com.example.ui.screens.MonitorScreen
import com.example.ui.theme.MultiAgentTheme
import org.junit.Assert.assertEquals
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

    @Test
    fun employeesScreen_showsDeleteOnEmployeesNotMainAndConfirmsBeforeDeleting() {
        val agents = AppDatabase.defaultAgentSeeds()
        var deletedAgent: AgentEntity? = null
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
                        onDeleteEmployee = { deletedAgent = it },
                        onAddEmployee = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Main Agent cannot be deleted
        composeRule.onNodeWithTag("agent_delete_btn_main-agent").assertDoesNotExist()
        // Employee cards have delete button
        composeRule.onNodeWithTag("agent_delete_btn_agent-1").assertIsDisplayed()

        composeRule.onNodeWithTag("agent_delete_btn_agent-1").performClick()
        composeRule.waitForIdle()
        // Confirmation dialog appears before deleting
        composeRule.onNodeWithText("Delete Agent 1?").assertIsDisplayed()
        assertEquals(null, deletedAgent)

        composeRule.onNodeWithTag("confirm_delete_agent_button").performClick()
        composeRule.waitForIdle()
        assertEquals("agent-1", deletedAgent?.id)
    }

    @Test
    fun providerDropdown_matchesExactWebOrderAndAgentSettingsShowsPersistedAndPinnedModelsOnRevisit() {
        val expectedProviders = listOf(
            "Meta", "Google Gemini", "OpenAI", "Anthropic Claude",
            "OpenRouter", "Groq", "DeepSeek"
        )
        assertEquals(
            expectedProviders,
            ProviderPresets.knownProviders.map { it.name }
        )

        val mainAgent = AppDatabase.defaultAgentSeeds().first().copy(
            apiKey = "sk-test",
            selectedModel = "gpt-4o"
        )
        val persistedModels = listOf(
            ModelEntryEntity(
                agentId = mainAgent.id,
                modelId = "gpt-4o",
                category = "Best overall",
                testStatus = "WORKING",
                latencyMs = 310L,
                inPicker = true
            ),
            ModelEntryEntity(
                agentId = mainAgent.id,
                modelId = "gpt-4o-mini",
                category = "Light & cheap",
                testStatus = "WORKING",
                latencyMs = 190L,
                inPicker = true
            )
        )
        var addedManual: String? = null
        var toggledPin: Pair<String, Boolean>? = null

        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    AgentSettingsScreen(
                        agent = mainAgent,
                        models = persistedModels,
                        isFetchingModels = false,
                        isBatchTesting = false,
                        batchElapsedSeconds = 0,
                        isInsecureUrl = { false },
                        onBack = {},
                        onOpenCall = {},
                        onRefreshModels = {},
                        onAddManualModel = { _, m -> addedManual = m },
                        onToggleModelPinned = { _, m, p -> toggledPin = m to p },
                        onStartOrStopBatchTest = { _, _ -> },
                        onSave = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Persisted models and dropdown render immediately on revisit without reloading
        composeRule.onNodeWithTag("settings_model_dropdown").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("2 working", substring = true).fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithText("Chat picker models (2/4 shown in Chat)").assertIsDisplayed()

        // Provider dropdown opens showing all 7 providers from Meta down to DeepSeek without clipping
        composeRule.onNodeWithTag("settings_provider_dropdown").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Meta").assertIsDisplayed()
        composeRule.onNodeWithText("Anthropic Claude").assertIsDisplayed()
        composeRule.onNodeWithText("Groq").assertIsDisplayed()
        composeRule.onNodeWithText("DeepSeek").assertIsDisplayed()

        // Select Groq to close dropdown, then toggle manual model & test pin button
        composeRule.onNodeWithText("Groq").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_toggle_manual_model").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_add_model_button").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_add_model_button").performClick()
        composeRule.waitForIdle()
        assertEquals("gpt-4o", addedManual)

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Best overall"))
        composeRule.onNodeWithText("Best overall").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("model_pin_btn_gpt-4o").performClick()
        composeRule.waitForIdle()
        assertEquals("gpt-4o" to false, toggledPin)
    }
}
