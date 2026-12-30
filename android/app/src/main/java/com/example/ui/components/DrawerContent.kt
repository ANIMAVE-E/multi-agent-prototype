package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Power
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Power
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.data.local.ChatThreadEntity
import com.example.ui.AppUpdateUiState
import com.example.ui.theme.MultiAgentThemeTokens

enum class DrawerDestination(
    val route: String,
    val label: String
) {
    CHAT("chat", "Chat"),
    EMPLOYEES("employees", "Employees"),
    MONITOR("monitor", "Monitor"),
    VM("vm", "VM"),
    MCP("mcp", "MCP"),
    GUIDE("guide", "Guide")
}

@Composable
fun MultiAgentDrawerContent(
    currentRoute: String,
    threads: List<ChatThreadEntity>,
    activeThreadId: String?,
    isDarkTheme: Boolean,
    onNavigate: (DrawerDestination) -> Unit,
    onNewChat: () -> Unit,
    onSelectThread: (ChatThreadEntity) -> Unit,
    onDeleteThread: (String) -> Unit,
    onToggleTheme: () -> Unit,
    onClearDataClick: () -> Unit,
    currentVersionName: String = BuildConfig.VERSION_NAME,
    currentVersionCode: Int = BuildConfig.VERSION_CODE,
    updateUiState: AppUpdateUiState = AppUpdateUiState.Idle,
    onCheckForUpdatesClick: () -> Unit = {},
    onOpenUpdateDialog: () -> Unit = {}
) {
    val semantic = MultiAgentThemeTokens.semantic

    ModalDrawerSheet(
        drawerContainerColor = semantic.drawerContainer,
        drawerContentColor = semantic.textPrimary,
        drawerTonalElevation = 0.dp,
        drawerShape = RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp),
        modifier = Modifier
            .width(310.dp)
            .drawBehind {
                drawLine(
                    color = semantic.borderSubtle,
                    start = Offset(size.width - 0.5.dp.toPx(), 0f),
                    end = Offset(size.width - 0.5.dp.toPx(), size.height),
                    strokeWidth = 1.dp.toPx()
                )
            }
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth()
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
        ) {
            // Header
            item(key = "header") {
                Column(modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = semantic.textPrimary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.app_subtitle_prototype),
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.6.sp),
                        color = semantic.textSecondary
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Primary Navigation
            items(DrawerDestination.entries, key = { "nav_${it.route}" }) { dest ->
                val selected = currentRoute == dest.route
                val icon = when (dest) {
                    DrawerDestination.CHAT -> if (selected) Icons.Rounded.ChatBubble else Icons.Outlined.ChatBubbleOutline
                    DrawerDestination.EMPLOYEES -> if (selected) Icons.Rounded.Group else Icons.Outlined.Group
                    DrawerDestination.MONITOR -> Icons.Rounded.MonitorHeart
                    DrawerDestination.VM -> Icons.Rounded.MonitorHeart
                    DrawerDestination.MCP -> if (selected) Icons.Rounded.Power else Icons.Outlined.Power
                    DrawerDestination.GUIDE -> Icons.Outlined.Book
                }
                DrawerNavRow(
                    icon = icon,
                    label = dest.label,
                    selected = selected,
                    onClick = { onNavigate(dest) },
                    testTag = "drawer_nav_${dest.route}"
                )
            }

            // Chats Section Header + New Chat Button
            item(key = "chats_header") {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "CHATS",
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.5.sp),
                    color = semantic.textSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
                Surface(
                    onClick = onNewChat,
                    shape = RoundedCornerShape(14.dp),
                    color = semantic.inputContainer,
                    border = BorderStroke(1.dp, semantic.borderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("drawer_new_chat_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = semantic.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "New chat",
                            style = MaterialTheme.typography.titleSmall,
                            color = semantic.textPrimary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Saved Chats List
            items(threads, key = { it.id }) { thread ->
                val isSelected = thread.id == activeThreadId && currentRoute == DrawerDestination.CHAT.route
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) semantic.pillContainer else Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectThread(thread) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = thread.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isSelected) semantic.textPrimary else semantic.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 12.dp)
                        )
                        IconButton(onClick = { onDeleteThread(thread.id) }) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.cd_delete_item),
                                tint = semantic.textTertiary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // Settings Section (Theme, Clear Data, Version + Check for Updates)
            item(key = "settings_section") {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = semantic.borderSubtle, thickness = 1.dp)
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "SETTINGS",
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.5.sp),
                    color = semantic.textSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )

                // Dark / Light Theme Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onToggleTheme)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .testTag("drawer_theme_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (isDarkTheme) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                            contentDescription = null,
                            tint = semantic.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = if (isDarkTheme) "Dark theme" else "Light theme",
                            style = MaterialTheme.typography.bodyMedium,
                            color = semantic.textPrimary
                        )
                    }
                    Switch(
                        checked = isDarkTheme,
                        onCheckedChange = { onToggleTheme() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = semantic.userBubbleContent,
                            checkedTrackColor = semantic.userBubbleContainer,
                            uncheckedThumbColor = semantic.textSecondary,
                            uncheckedTrackColor = semantic.pillContainer
                        )
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Clear saved data button
                Surface(
                    onClick = onClearDataClick,
                    shape = RoundedCornerShape(14.dp),
                    color = semantic.inputContainer,
                    border = BorderStroke(1.dp, semantic.borderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("drawer_clear_data_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = semantic.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Clear saved data",
                            style = MaterialTheme.typography.titleSmall,
                            color = semantic.textPrimary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // App Version & Check for Updates
                val openDialogInsteadOfChecking = updateUiState is AppUpdateUiState.Available ||
                    updateUiState is AppUpdateUiState.Downloading ||
                    updateUiState is AppUpdateUiState.ReadyToInstall ||
                    (updateUiState is AppUpdateUiState.Error && updateUiState.info != null)

                Surface(
                    onClick = {
                        if (openDialogInsteadOfChecking) {
                            onOpenUpdateDialog()
                        } else {
                            onCheckForUpdatesClick()
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = semantic.inputContainer,
                    border = BorderStroke(1.dp, semantic.borderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .testTag("drawer_check_updates_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (updateUiState is AppUpdateUiState.Checking) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = semantic.textPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.SystemUpdate,
                                    contentDescription = stringResource(R.string.cd_check_updates),
                                    tint = semantic.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Check for updates",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = semantic.textPrimary
                                )
                                Text(
                                    text = "Version $currentVersionName ($currentVersionCode)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = semantic.textSecondary
                                )
                            }
                        }

                        val badgeText = when (updateUiState) {
                            is AppUpdateUiState.Available -> "Update"
                            is AppUpdateUiState.Downloading -> {
                                val pct = updateUiState.progressFraction?.let { "${(it * 100).toInt()}%" } ?: "..."
                                pct
                            }
                            is AppUpdateUiState.ReadyToInstall -> "Install"
                            else -> null
                        }
                        if (badgeText != null) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = semantic.greenContainer,
                                border = BorderStroke(1.dp, semantic.green.copy(alpha = 0.5f))
                            ) {
                                Box(modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)) {
                                    Text(
                                        text = badgeText,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = semantic.green
                                    )
                                }
                            }
                        }
                    }
                }

                val statusLine: Pair<String, Color>? = when (updateUiState) {
                    is AppUpdateUiState.Checking -> "Checking for updates…" to semantic.textSecondary
                    is AppUpdateUiState.UpToDate -> "You are on the latest version" to semantic.green
                    is AppUpdateUiState.Available ->
                        "Update available: v${updateUiState.info.versionName} (${updateUiState.info.versionCode})" to semantic.amber
                    is AppUpdateUiState.Downloading ->
                        "Downloading v${updateUiState.info.versionName}…" to semantic.textPrimary
                    is AppUpdateUiState.ReadyToInstall ->
                        "Update v${updateUiState.info.versionName} ready to install" to semantic.green
                    is AppUpdateUiState.Error -> updateUiState.message to semantic.red
                    is AppUpdateUiState.Idle -> null
                }

                if (statusLine != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = statusLine.first,
                        style = MaterialTheme.typography.bodySmall,
                        color = statusLine.second,
                        modifier = Modifier
                            .padding(horizontal = 8.dp)
                            .testTag("drawer_update_status_text")
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerNavRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val semantic = MultiAgentThemeTokens.semantic
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) semantic.pillContainer else Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 2.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) semantic.textPrimary else semantic.textSecondary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = if (selected) semantic.textPrimary else semantic.textSecondary
            )
        }
    }
}
