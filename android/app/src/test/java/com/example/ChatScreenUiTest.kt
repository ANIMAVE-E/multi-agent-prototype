package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.example.data.local.AppDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatThreadEntity
import com.example.data.local.ModelEntryEntity
import com.example.data.network.AppUpdateInfo
import com.example.ui.AppUpdateUiState
import com.example.ui.components.AppUpdateDialog
import com.example.ui.components.DrawerDestination
import com.example.ui.components.MultiAgentDrawerContent
import com.example.ui.screens.ChatScreen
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
class ChatScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun chatScreen_at354dp_matchesAllChecklistGeometryAndControls() {
        val agents = AppDatabase.defaultAgentSeeds()
        val mainAgent = agents.first()

        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    ChatScreen(
                        agents = agents,
                        activeAgent = mainAgent,
                        messages = emptyList(),
                        isSending = false,
                        prefillText = null,
                        onPrefillConsumed = {},
                        onOpenDrawer = {},
                        onOpenCall = {},
                        onSelectAgent = {},
                        onOpenAgentSettings = {},
                        onSendMessage = { _, _, _ -> }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Not-configured empty state preserved ("Main Agent" appears in empty state & shelf chip)
        assertTrue(composeRule.onAllNodesWithText("Main Agent").fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithText("Configure endpoint").assertIsDisplayed()

        // 2. Hamburger menu is removed on Chat only; top-right call pill remains 58dp wide
        composeRule.onNodeWithTag("top_menu_button").assertDoesNotExist()
        val callBounds = composeRule.onNodeWithTag("top_call_button").getUnclippedBoundsInRoot()
        val callWidth = (callBounds.right - callBounds.left).value
        assertEquals(58f, callWidth, 1.5f)

        // 3. Composer has small side margins (~8dp) and overlays shelf with zero gap/seam
        val composerBounds = composeRule.onNodeWithTag("chat_composer_card").getUnclippedBoundsInRoot()
        val shelfBounds = composeRule.onNodeWithTag("chat_bottom_shelf").getUnclippedBoundsInRoot()
        assertTrue("Expected small left margin <= 10dp, got ${composerBounds.left}", composerBounds.left <= 10.dp)
        assertTrue("Expected small right margin <= 10dp, got ${354.dp - composerBounds.right}", (354.dp - composerBounds.right) <= 10.dp)
        assertTrue("Composer must overlap shelf (composer.bottom > shelf.top)", composerBounds.bottom > shelfBounds.top)
        assertTrue("Shelf should sit right at bottom with no large gap", (780.dp - shelfBounds.bottom) <= 8.dp)

        // 4. Top-right composer orb/3-dot button is completely removed (Point 5)
        composeRule.onNodeWithTag("chat_composer_orb_button").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_composer_status_dot").assertDoesNotExist()

        // 5. Paperclip, mic, send button displayed
        composeRule.onNodeWithTag("chat_attach_button").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_mic_button").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_send_button").assertIsDisplayed()

        // 6. Shelf left (robot + folder) and right (chip + Add API) aligned cleanly inside shelf
        val robotBounds = composeRule.onNodeWithTag("chat_agent_switcher").getUnclippedBoundsInRoot()
        val folderBounds = composeRule.onNodeWithTag("chat_open_threads_button").getUnclippedBoundsInRoot()
        val chipBounds = composeRule.onNodeWithTag("chat_model_chip").getUnclippedBoundsInRoot()
        composeRule.onNodeWithText("Add API").assertIsDisplayed()
        assertTrue("Robot should be left of folder", robotBounds.left < folderBounds.left)
        assertTrue("Folder should be left of right chip", folderBounds.right < chipBounds.left)
        assertTrue("Right chip should stay inside shelf", chipBounds.right <= shelfBounds.right)

        // 7. Compact tick-only picker
        composeRule.onNodeWithTag("chat_agent_switcher").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Agent 1").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Selected").assertIsDisplayed()
    }

    @Test
    fun chatScreen_whenConfiguredWithConversation_displaysBubblesAndModelOnShelf() {
        val configuredMain = AppDatabase.defaultAgentSeeds().first().copy(
            apiKey = "sk-test",
            selectedModel = "gpt-4o-mini"
        )
        val msgs = listOf(
            ChatMessageEntity(
                id = "m1",
                threadId = "t1",
                senderType = "USER",
                content = "Check status",
                createdAt = 1000L
            ),
            ChatMessageEntity(
                id = "m2",
                threadId = "t1",
                senderType = "AGENT",
                agentId = "main-agent",
                agentLabel = "Leader",
                modelId = "gpt-4o-mini",
                content = "All systems operational.",
                createdAt = 2000L
            )
        )
        composeRule.setContent {
            MultiAgentTheme(darkTheme = false) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    ChatScreen(
                        agents = listOf(configuredMain),
                        activeAgent = configuredMain,
                        messages = msgs,
                        isSending = false,
                        prefillText = null,
                        onPrefillConsumed = {},
                        onOpenDrawer = {},
                        onOpenCall = {},
                        onSelectAgent = {},
                        onOpenAgentSettings = {},
                        onSendMessage = { _, _, _ -> }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(2, composeRule.onAllNodesWithText("gpt-4o-mini").fetchSemanticsNodes().size)
        composeRule.onNodeWithText("Check status").assertIsDisplayed()
        composeRule.onNodeWithText("All systems operational.").assertIsDisplayed()
    }

    @Test
    fun chatScreen_swipeFromLeftEdgeOpensDrawer() {
        val agents = AppDatabase.defaultAgentSeeds()
        val mainAgent = agents.first()

        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                val drawerState = rememberDrawerState(DrawerValue.Closed)
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    ModalNavigationDrawer(
                        drawerState = drawerState,
                        gesturesEnabled = true,
                        drawerContent = {
                            MultiAgentDrawerContent(
                                currentRoute = DrawerDestination.CHAT.route,
                                threads = emptyList(),
                                activeThreadId = null,
                                isDarkTheme = true,
                                onNavigate = {},
                                onNewChat = {},
                                onSelectThread = {},
                                onDeleteThread = {},
                                onToggleTheme = {},
                                onClearDataClick = {},
                                currentVersionName = "1.5.2",
                                currentVersionCode = 40
                            )
                        }
                    ) {
                        ChatScreen(
                            agents = agents,
                            activeAgent = mainAgent,
                            messages = emptyList(),
                            isSending = false,
                            prefillText = null,
                            onPrefillConsumed = {},
                            onOpenDrawer = {},
                            onOpenCall = {},
                            onSelectAgent = {},
                            onOpenAgentSettings = {},
                            onSendMessage = { _, _, _ -> }
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("top_menu_button").assertDoesNotExist()

        composeRule.onNodeWithTag("chat_composer_card").performTouchInput {
            swipeRight(startX = 2f, endX = 300f)
        }
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Check for updates"))
        composeRule.onNodeWithText("Check for updates").assertIsDisplayed()
        composeRule.onNodeWithText("Version 1.5.2 (40)").assertIsDisplayed()
    }

    @Test
    fun drawerContent_rendersAllNavigationAndSettingsUpdateControls() {
        val thread = ChatThreadEntity("t1", "Team check", "main-agent", 1000L, 1000L)
        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                MultiAgentDrawerContent(
                    currentRoute = DrawerDestination.CHAT.route,
                    threads = listOf(thread),
                    activeThreadId = "t1",
                    isDarkTheme = true,
                    onNavigate = {},
                    onNewChat = {},
                    onSelectThread = {},
                    onDeleteThread = {},
                    onToggleTheme = {},
                    onClearDataClick = {},
                    currentVersionName = "1.5.2",
                    currentVersionCode = 40,
                    updateUiState = AppUpdateUiState.UpToDate("1.5.2", 40)
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Multi Agent").assertIsDisplayed()
        composeRule.onNodeWithText("PROTOTYPE").assertIsDisplayed()
        composeRule.onNodeWithText("New chat").assertIsDisplayed()
        composeRule.onNodeWithText("Team check").assertIsDisplayed()
        composeRule.onNodeWithText("Dark theme").assertIsDisplayed()
        composeRule.onNodeWithText("Clear saved data").assertIsDisplayed()
        composeRule.onNodeWithText("Check for updates").assertIsDisplayed()
        composeRule.onNodeWithText("Version 1.5.2 (40)").assertIsDisplayed()
        composeRule.onNodeWithText("You are on the latest version").assertIsDisplayed()
    }

    @Test
    fun appUpdateDialog_displaysDownloadProgressWhenDownloading() {
        val info = AppUpdateInfo(
            versionName = "1.6.0",
            versionCode = 41,
            directApkUrl = "https://github.com/ANIMAVE-E/multi-agent-prototype/releases/download/v1.6.0/app-release.apk"
        )
        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                AppUpdateDialog(
                    state = AppUpdateUiState.Downloading(
                        info = info,
                        bytesDownloaded = 2L * 1024L * 1024L,
                        totalBytes = 4L * 1024L * 1024L
                    ),
                    onDismiss = {},
                    onDownload = {},
                    onCancelDownload = {},
                    onWaitingForPermission = {},
                    onInstallerError = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Downloading update").assertIsDisplayed()
        composeRule.onNodeWithTag("update_download_progress").assertIsDisplayed()
        composeRule.onNodeWithText("Downloading APK… 50% (2.0 MB / 4.0 MB)").assertIsDisplayed()
    }

    @Test
    fun chatScreen_modelChipStaysInChatShowsTop4ModelsAndThinkingDots() {
        val mainAgent = AppDatabase.defaultAgentSeeds().first().copy(
            apiKey = "sk-test",
            selectedModel = "gpt-4o-mini"
        )
        val models = (1..6).map { idx ->
            ModelEntryEntity(
                agentId = mainAgent.id,
                modelId = "model-$idx",
                category = "Other",
                testStatus = if (idx <= 5) "WORKING" else "UNTESTED",
                latencyMs = (idx * 100L),
                inPicker = idx in 1..3
            )
        } + ModelEntryEntity(
            agentId = mainAgent.id,
            modelId = "gpt-4o-mini",
            category = "Other",
            testStatus = "WORKING",
            latencyMs = 90L,
            inPicker = true
        )

        var settingsOpened = false
        var selectedModelId: String? = null

        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    ChatScreen(
                        agents = listOf(mainAgent),
                        activeAgent = mainAgent,
                        allModels = models,
                        messages = listOf(
                            ChatMessageEntity(
                                id = "m1",
                                threadId = "t1",
                                senderType = "USER",
                                content = "hi",
                                createdAt = 1000L
                            )
                        ),
                        isSending = true,
                        prefillText = null,
                        onPrefillConsumed = {},
                        onOpenDrawer = {},
                        onOpenCall = {},
                        onSelectAgent = {},
                        onSelectModel = { _, modelId -> selectedModelId = modelId },
                        onOpenAgentSettings = { settingsOpened = true },
                        onSendMessage = { _, _, _ -> }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Animated 3-dot thinking bubble appears while waiting; never stuck text
        composeRule.onNodeWithTag("chat_thinking_indicator").assertIsDisplayed()
        composeRule.onNodeWithText("Waiting for endpoint response…").assertDoesNotExist()

        // Tapping model chip opens in-chat top-4 picker and never navigates to Agent Settings
        composeRule.onNodeWithTag("chat_model_chip").performClick()
        composeRule.waitForIdle()
        assertTrue(!settingsOpened)
        composeRule.onNodeWithTag("chat_model_picker_menu").assertIsDisplayed()
        composeRule.onNodeWithText("model-1").assertIsDisplayed()
        composeRule.onNodeWithText("model-2").assertIsDisplayed()
        composeRule.onNodeWithText("model-3").assertIsDisplayed()
        // 5th/6th unpinned models should not exceed top 4 cap
        composeRule.onNodeWithText("model-5").assertDoesNotExist()
        composeRule.onNodeWithText("model-6").assertDoesNotExist()

        // Selecting a model stays in Chat and invokes callback
        composeRule.onNodeWithText("model-2").performClick()
        composeRule.waitForIdle()
        assertEquals("model-2", selectedModelId)
        assertTrue(!settingsOpened)
    }

    @Test
    fun chatScreen_scrollDownActivatesLocalizedTopHeaderFrost() {
        val mainAgent = AppDatabase.defaultAgentSeeds().first().copy(
            apiKey = "sk-test",
            selectedModel = "gpt-4o-mini"
        )
        val longMsgs = (1..20).map { i ->
            ChatMessageEntity(
                id = "m-$i",
                threadId = "t1",
                senderType = if (i % 2 == 1) "USER" else "AGENT",
                agentId = mainAgent.id,
                agentLabel = "Leader",
                modelId = "gpt-4o-mini",
                content = "Line $i: Detailed status output from the multi-agent pipeline to allow scrolling.",
                createdAt = i * 1000L
            )
        }
        composeRule.setContent {
            MultiAgentTheme(darkTheme = true) {
                Box(modifier = Modifier.size(width = 354.dp, height = 780.dp)) {
                    ChatScreen(
                        agents = listOf(mainAgent),
                        activeAgent = mainAgent,
                        messages = longMsgs,
                        isSending = false,
                        prefillText = null,
                        onPrefillConsumed = {},
                        onOpenDrawer = {},
                        onOpenCall = {},
                        onSelectAgent = {},
                        onOpenAgentSettings = {},
                        onSendMessage = { _, _, _ -> }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        // Chat auto-scrolls to newest bottom message, so return to top (item 0) first
        composeRule.onNode(hasScrollAction()).performScrollToIndex(0)
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("top_header_frost").assertDoesNotExist()

        // Scroll down through messages -> thin localized header frost appears only over header area
        composeRule.onNode(hasScrollAction()).performTouchInput {
            swipeUp()
        }
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.waitForIdle()
        val frostBounds = composeRule.onNodeWithTag("top_header_frost").getUnclippedBoundsInRoot()
        assertTrue("Top header frost must stay localized to top header band", frostBounds.bottom < 120.dp)
    }
}
