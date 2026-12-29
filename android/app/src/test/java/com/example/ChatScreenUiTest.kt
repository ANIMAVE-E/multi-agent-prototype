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
import androidx.compose.ui.unit.dp
import com.example.data.local.AppDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatThreadEntity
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

        // 2. Top-right call pill is 58dp wide (non-circular pill)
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

        // 4. Glossy dot is in top-right of composer
        val dotBounds = composeRule.onNodeWithTag("chat_composer_status_dot", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Status dot should be in right half of composer", dotBounds.left > composerBounds.right - 30.dp)
        assertTrue("Status dot should be near top of composer", dotBounds.top < composerBounds.top + 24.dp)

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
    fun drawerContent_rendersAllNavigationAndSettingsControls() {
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
                    onClearDataClick = {}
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
    }
}
