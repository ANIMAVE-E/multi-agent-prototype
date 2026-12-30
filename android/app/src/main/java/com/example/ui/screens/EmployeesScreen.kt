package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.R
import com.example.data.local.AgentEntity
import com.example.ui.AppViewModel
import com.example.ui.components.AgentGlyph
import com.example.ui.components.DarkSurfaceCard
import com.example.ui.components.DarkTextField
import com.example.ui.components.OutlinedPillButton
import com.example.ui.components.PrimaryPillButton
import com.example.ui.components.StatusDot
import com.example.ui.components.TickCircleBadge
import com.example.ui.components.TopFloatingBar
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MultiAgentThemeTokens

@Composable
fun EmployeesScreen(
    agents: List<AgentEntity>,
    testingAgentIds: Set<String>,
    isTestingAll: Boolean,
    onOpenDrawer: () -> Unit,
    onOpenCall: () -> Unit,
    onTestAll: () -> Unit,
    onTestAgent: (AgentEntity) -> Unit,
    onOpenAgentSettings: (String) -> Unit,
    onOpenAgentChat: (String) -> Unit,
    onSaveChatbotLink: (AgentEntity, String) -> Unit,
    onAddEmployee: (String) -> Unit,
    onDeleteEmployee: (AgentEntity) -> Unit = {}
) {
    val semantic = MultiAgentThemeTokens.semantic
    val employeeCount = agents.count { !it.isLeader }
    val listState = rememberLazyListState()
    val isScrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 4 }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    var chatbotDialogAgent by remember { mutableStateOf<AgentEntity?>(null) }
    var deleteDialogAgent by remember { mutableStateOf<AgentEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .align(Alignment.TopCenter)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusTop + 66.dp,
                bottom = 12.dp
            ),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            item(key = "header") {
                Column(modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Employees",
                            style = MaterialTheme.typography.headlineMedium,
                            color = semantic.textPrimary
                        )
                        Text(
                            text = "$employeeCount employees under Main",
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.textSecondary,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Exact web .emp-test-row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Ping every agent, check chatbot links, prove delegation — result inside each card",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = semantic.textSecondary,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        )
                        PrimaryPillButton(
                            text = "Test",
                            loading = isTestingAll,
                            leadingIcon = Icons.Outlined.PlayCircle,
                            onClick = onTestAll,
                            testTag = "employees_test_all_button",
                            compact = true
                        )
                    }
                }
            }

            items(agents, key = { it.id }) { agent ->
                EmployeeCard(
                    agent = agent,
                    isTesting = testingAgentIds.contains(agent.id),
                    onOpenSettings = { onOpenAgentSettings(agent.id) },
                    onDeleteClick = { deleteDialogAgent = agent },
                    onTest = { onTestAgent(agent) },
                    onOpenChat = { onOpenAgentChat(agent.id) },
                    onChatbotLinkClick = { chatbotDialogAgent = agent }
                )
            }

            // Exact web .add-employee-btn (full-width white pill)
            item(key = "add_employee") {
                PrimaryPillButton(
                    text = "Add employee",
                    leadingIcon = Icons.Rounded.Add,
                    onClick = { showAddDialog = true },
                    testTag = "employees_add_button",
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(18.dp))
            }
        }

        TopFloatingBar(
            showBack = false,
            onLeftClick = onOpenDrawer,
            onCallClick = onOpenCall,
            isScrolled = isScrolled,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .zIndex(2f)
        )
    }

    chatbotDialogAgent?.let { target ->
        ChatbotLinkDialog(
            agent = target,
            onDismiss = { chatbotDialogAgent = null },
            onSave = { url ->
                onSaveChatbotLink(target, url)
                chatbotDialogAgent = null
            }
        )
    }

    deleteDialogAgent?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteDialogAgent = null },
            containerColor = semantic.cardContainer,
            titleContentColor = semantic.textPrimary,
            textContentColor = semantic.textSecondary,
            title = { Text("Delete ${target.name}?") },
            text = {
                Text("This removes ${target.name} and its saved model benchmarks from this device.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteEmployee(target)
                        deleteDialogAgent = null
                    },
                    modifier = Modifier.testTag("confirm_delete_agent_button")
                ) {
                    Text("Delete", color = semantic.red)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteDialogAgent = null }) {
                    Text("Cancel", color = semantic.textSecondary)
                }
            }
        )
    }

    if (showAddDialog) {
        AddEmployeeDialog(
            onDismiss = { showAddDialog = false },
            onAdd = { name ->
                onAddEmployee(name)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun EmployeeCard(
    agent: AgentEntity,
    isTesting: Boolean,
    onOpenSettings: () -> Unit,
    onDeleteClick: () -> Unit,
    onTest: () -> Unit,
    onOpenChat: () -> Unit,
    onChatbotLinkClick: () -> Unit
) {
    val semantic = MultiAgentThemeTokens.semantic
    val dotColor = when {
        agent.isReady -> semantic.green
        agent.lastPingPassed == false -> semantic.red
        agent.isConfigured -> semantic.amber
        else -> semantic.red
    }

    // Exact web .agent compact padding (11px 15px 10px), 16dp radius
    DarkSurfaceCard(
        cornerRadius = 16.dp,
        contentPadding = PaddingValues(start = 14.dp, end = 10.dp, top = 5.dp, bottom = 8.dp)
    ) {
        // Header row: glyph + name + 9dp ready dot | optional delete (employees only) + gear icon
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                AgentGlyph(iconType = agent.iconType, tint = semantic.textPrimary, size = 18.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = agent.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                    color = semantic.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(7.dp))
                StatusDot(color = dotColor, size = 9.dp, pulsing = isTesting)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!agent.isLeader) {
                    IconButton(
                        onClick = onDeleteClick,
                        modifier = Modifier.size(36.dp).testTag("agent_delete_btn_${agent.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Delete ${agent.name}",
                            tint = semantic.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.size(36.dp).testTag("agent_settings_btn_${agent.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = stringResource(R.string.cd_agent_settings),
                        tint = if (semantic.isDark) Color(0xFFD4D4D8) else semantic.textPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        Text(
            text = if (agent.isLeader) "Leader — ${agent.name}" else agent.role,
            style = MaterialTheme.typography.bodySmall,
            color = semantic.textSecondary,
            modifier = Modifier.padding(end = 4.dp)
        )

        Spacer(modifier = Modifier.height(3.dp))

        // Model row with unified 18dp bold green/red/muted tick circle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = agent.selectedModel.ifBlank { "not configured" },
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = if (agent.selectedModel.isBlank()) semantic.textTertiary else semantic.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            TickCircleBadge(
                passed = agent.lastPingPassed,
                contentDescription = when (agent.lastPingPassed) {
                    true -> "Passed"
                    false -> "Failed"
                    null -> "Untested"
                }
            )
        }

        // Optional chatbot link row for employees
        if (!agent.isLeader && agent.chatbotLink.isNotBlank()) {
            Spacer(modifier = Modifier.height(5.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Link,
                        contentDescription = null,
                        tint = semantic.textSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = agent.chatbotLink.removePrefix("https://").removePrefix("http://"),
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TickCircleBadge(
                    passed = if (agent.chatbotVerified) true else null,
                    contentDescription = if (agent.chatbotVerified) "Link verified" else "Unverified"
                )
            }
        }

        Spacer(modifier = Modifier.height(3.dp))

        val statusSummary = when {
            isTesting -> "Testing endpoint…"
            agent.lastPingPassed == true -> "Last: Passed · ${AppViewModel.formatLatency(agent.lastPingLatencyMs)}"
            agent.lastPingPassed == false -> "Last: Failed · ${agent.lastPingError?.take(48) ?: "error"}"
            agent.isConfigured -> "Last: Not tested yet"
            else -> "Last: Enter API key & model in Settings"
        }
        Text(
            text = statusSummary,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
            color = if (agent.lastPingPassed == false) semantic.red else semantic.textSecondary,
            modifier = Modifier.padding(end = 4.dp)
        )

        Spacer(modifier = Modifier.height(6.dp))
        HorizontalDivider(
            color = semantic.borderSubtle,
            thickness = 1.dp,
            modifier = Modifier.padding(end = 3.dp)
        )
        Spacer(modifier = Modifier.height(6.dp))

        if (agent.isLeader) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 3.dp),
                horizontalArrangement = Arrangement.End
            ) {
                PrimaryPillButton(
                    text = "Test",
                    loading = isTesting,
                    onClick = onTest,
                    testTag = "agent_test_btn_${agent.id}",
                    compact = true
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedPillButton(
                    text = "Open",
                    onClick = onOpenChat,
                    testTag = "agent_open_btn_${agent.id}",
                    compact = true
                )
                Spacer(modifier = Modifier.weight(1f))
                PrimaryPillButton(
                    text = "Test",
                    loading = isTesting,
                    onClick = onTest,
                    testTag = "agent_test_btn_${agent.id}",
                    compact = true
                )
                OutlinedPillButton(
                    text = "Link",
                    leadingIcon = Icons.Outlined.Link,
                    borderColor = semantic.borderSubtle,
                    onClick = onChatbotLinkClick,
                    testTag = "agent_chatbot_btn_${agent.id}",
                    compact = true
                )
            }
        }
    }
}

@Composable
private fun ChatbotLinkDialog(
    agent: AgentEntity,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var url by remember { mutableStateOf(agent.chatbotLink) }
    val semantic = MultiAgentThemeTokens.semantic

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = semantic.cardContainer,
        titleContentColor = semantic.textPrimary,
        textContentColor = semantic.textSecondary,
        title = { Text("${agent.name} — Chatbot link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Enter an optional HTTP/HTTPS chatbot bridge URL to verify alongside this employee.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.textSecondary
                )
                DarkTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = "Bridge URL",
                    placeholder = "https://your-chatbot.example",
                    monospace = true
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(url) }) {
                Text("Save & check", color = semantic.textPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = semantic.textSecondary)
            }
        }
    )
}

@Composable
private fun AddEmployeeDialog(
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    val semantic = MultiAgentThemeTokens.semantic

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = semantic.cardContainer,
        titleContentColor = semantic.textPrimary,
        title = { Text("Add employee") },
        text = {
            DarkTextField(
                value = name,
                onValueChange = { name = it },
                label = "Employee name",
                placeholder = "e.g. Research Agent"
            )
        },
        confirmButton = {
            TextButton(onClick = { onAdd(name) }) {
                Text("Add", color = semantic.textPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = semantic.textSecondary)
            }
        }
    )
}
