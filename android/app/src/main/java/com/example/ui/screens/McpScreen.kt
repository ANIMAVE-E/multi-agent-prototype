package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.R
import com.example.data.local.McpServerEntity
import com.example.data.network.ProviderPresets
import com.example.ui.components.DarkDropdownField
import com.example.ui.components.DarkSurfaceCard
import com.example.ui.components.DarkTextField
import com.example.ui.components.OutlinedPillButton
import com.example.ui.components.PrimaryPillButton
import com.example.ui.components.StatusDot
import com.example.ui.components.TopFloatingBar
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MultiAgentThemeTokens
import kotlinx.coroutines.launch
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun McpScreen(
    servers: List<McpServerEntity>,
    testingMcpIds: Set<String>,
    isInsecureUrl: (String) -> Boolean,
    onOpenDrawer: () -> Unit,
    onOpenCall: () -> Unit,
    onAddServer: (McpServerEntity) -> Unit,
    onImportJson: (String, onSuccess: () -> Unit) -> Unit,
    onConnectBoard: (link: String, surface: String) -> Unit,
    onToggleEnabled: (McpServerEntity, Boolean) -> Unit,
    onTestServer: (McpServerEntity) -> Unit,
    onDeleteServer: (String) -> Unit
) {
    val semantic = MultiAgentThemeTokens.semantic
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val boardConnector = servers.firstOrNull { it.isBoardConnector }
    val regularServers = servers.filterNot { it.isBoardConnector }

    // Study Lab Board state
    var boardLink by remember { mutableStateOf(boardConnector?.serverUrl.orEmpty()) }
    var boardSurface by remember { mutableStateOf(boardConnector?.boardSurface ?: "Web board") }

    // Import JSON state
    var importJson by remember { mutableStateOf("") }

    // Add MCP Server form state
    var name by remember { mutableStateOf("") }
    var transport by remember { mutableStateOf("Streamable HTTP") }
    var serverUrl by remember { mutableStateOf("") }
    var stdioCommand by remember { mutableStateOf("") }
    var bridgeUrl by remember { mutableStateOf("") }
    var protocolVersion by remember { mutableStateOf("2024-11-05") }
    var bearerToken by remember { mutableStateOf("") }
    var headersText by remember { mutableStateOf("") }

    val isScrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 4 }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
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
                bottom = 14.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            item(key = "header") {
                Column(modifier = Modifier.padding(top = 6.dp)) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "MCP",
                            style = MaterialTheme.typography.headlineMedium,
                            color = semantic.textPrimary
                        )
                        Text(
                            text = "Any MCP server",
                            style = MaterialTheme.typography.bodyMedium,
                            color = semantic.textSecondary,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Streamable HTTP + SSE remote MCP: tools, resources, prompts. Custom headers / Bearer / OAuth token paste. Enabled tools (with schemas) go to Main and Employees. Saved only on this device; secrets masked.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = semantic.textSecondary
                    )
                }
            }

            // Presets Card
            item(key = "presets") {
                DarkSurfaceCard(cornerRadius = 18.dp, contentPadding = PaddingValues(14.dp)) {
                    Text(
                        text = "Presets",
                        style = MaterialTheme.typography.titleLarge,
                        color = semantic.textPrimary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ProviderPresets.mcpPresets.forEach { preset ->
                            Surface(
                                onClick = {
                                    name = preset.name
                                    transport = when (preset.transport) {
                                        "SSE" -> "SSE"
                                        "STDIO_BRIDGE" -> "Stdio (via bridge)"
                                        else -> "Streamable HTTP"
                                    }
                                    serverUrl = preset.serverUrl
                                    stdioCommand = preset.stdioCommand
                                    protocolVersion = preset.protocolVersion
                                    if (preset.headersTemplate.isNotBlank()) {
                                        headersText = preset.headersTemplate
                                    }
                                    scope.launch { listState.animateScrollToItem(listState.layoutInfo.totalItemsCount - 1) }
                                },
                                shape = RoundedCornerShape(22.dp),
                                color = semantic.inputContainer,
                                border = BorderStroke(1.dp, semantic.borderSubtle),
                                modifier = Modifier.testTag("mcp_preset_${preset.name.lowercase().replace(" ", "_")}")
                            ) {
                                Text(
                                    text = preset.label,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 13.sp
                                    ),
                                    color = semantic.textPrimary,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Templates only — tap fills the form; replace example URL / add token, then Test. Local stdio servers (command/args) cannot run directly on Android: save config + set a bridge URL.",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.textSecondary
                    )
                }
            }

            // Study Lab Board Card
            item(key = "board") {
                val isConnected = boardConnector?.connectionStatus == "CONNECTED"
                DarkSurfaceCard(cornerRadius = 18.dp, contentPadding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Study Lab Board",
                            style = MaterialTheme.typography.titleLarge,
                            color = semantic.textPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        StatusDot(
                            color = if (isConnected) semantic.green else semantic.red,
                            size = 9.dp
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Optional preset — Excalidraw board connector.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = semantic.textSecondary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (isConnected) {
                            "Connected · ${boardConnector.discoveredToolsCount} tools available."
                        } else {
                            "Not connected. Board: Connect → share link, paste here."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = semantic.textSecondary
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    DarkTextField(
                        value = boardLink,
                        onValueChange = { boardLink = it },
                        label = "One-time connect link",
                        placeholder = "Paste board connect link",
                        testTag = "mcp_board_link_input"
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    DarkDropdownField(
                        label = "Surface",
                        selected = boardSurface,
                        options = listOf("Web board", "Tablet board", "Read-only board"),
                        onSelect = { boardSurface = it }
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    PrimaryPillButton(
                        text = "Connect board",
                        loading = testingMcpIds.contains("study-lab-board"),
                        onClick = { onConnectBoard(boardLink, boardSurface) },
                        testTag = "mcp_connect_board_button"
                    )
                }
            }

            // Configured Servers List or Empty State Line
            if (regularServers.isEmpty()) {
                item(key = "empty_servers") {
                    Text(
                        text = "No MCP server yet. Add one below or import JSON.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = semantic.textSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                }
            } else {
                items(regularServers, key = { it.id }) { server ->
                    McpServerItemCard(
                        server = server,
                        isTesting = testingMcpIds.contains(server.id),
                        onToggleEnabled = { onToggleEnabled(server, it) },
                        onTest = { onTestServer(server) },
                        onDelete = { onDeleteServer(server.id) }
                    )
                }
            }

            // Import JSON config Card
            item(key = "import_json") {
                DarkSurfaceCard(cornerRadius = 18.dp, contentPadding = PaddingValues(14.dp)) {
                    Text(
                        text = "Import JSON config",
                        style = MaterialTheme.typography.titleLarge,
                        color = semantic.textPrimary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    DarkTextField(
                        value = importJson,
                        onValueChange = { importJson = it },
                        label = "mcpServers JSON",
                        placeholder = "{\"mcpServers\":{\"github\":{\"url\":\"https://.../mcp\",\"headers\":{\"Authorization\":\"Bearer ...\"}}}}",
                        singleLine = false,
                        minLines = 4,
                        maxLines = 8,
                        monospace = true,
                        cornerRadius = 12.dp,
                        containerColor = if (semantic.isDark) semantic.drawerContainer else semantic.inputContainer,
                        testTag = "mcp_import_json_input"
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    PrimaryPillButton(
                        text = "Import servers",
                        onClick = {
                            onImportJson(importJson) { importJson = "" }
                        },
                        testTag = "mcp_import_servers_button"
                    )
                }
            }

            // Add MCP server Form Card
            item(key = "add_form") {
                val showHttpWarning = serverUrl.isNotBlank() && isInsecureUrl(serverUrl)
                DarkSurfaceCard(cornerRadius = 18.dp, contentPadding = PaddingValues(14.dp)) {
                    Text(
                        text = "Add MCP server",
                        style = MaterialTheme.typography.titleLarge,
                        color = semantic.textPrimary
                    )
                    Spacer(modifier = Modifier.height(14.dp))

                    val mcpFieldBg = if (semantic.isDark) semantic.drawerContainer else semantic.inputContainer
                    DarkTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = "Name",
                        placeholder = "e.g. GitHub",
                        cornerRadius = 12.dp,
                        containerColor = mcpFieldBg,
                        testTag = "mcp_name_input"
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    DarkDropdownField(
                        label = "Transport",
                        selected = transport,
                        options = listOf("Streamable HTTP", "SSE", "Stdio (via bridge)"),
                        onSelect = { transport = it },
                        cornerRadius = 12.dp,
                        containerColor = mcpFieldBg
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    DarkTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = "Server URL (HTTP/SSE)",
                        placeholder = "https://.../mcp",
                        monospace = true,
                        cornerRadius = 12.dp,
                        containerColor = mcpFieldBg,
                        testTag = "mcp_server_url_input"
                    )
                    if (showHttpWarning) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = semantic.amber,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Remote HTTP URL is unencrypted. Prefer https:// for tokens.",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.amber
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))

                    DarkTextField(
                        value = stdioCommand,
                        onValueChange = { stdioCommand = it },
                        label = "Stdio command + args (stdio only)",
                        placeholder = "npx -y @modelcontextprotocol/server-filesystem",
                        monospace = true,
                        cornerRadius = 12.dp,
                        containerColor = mcpFieldBg
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    DarkTextField(
                        value = bridgeUrl,
                        onValueChange = { bridgeUrl = it },
                        label = "Bridge URL (stdio / CORS proxy host)",
                        placeholder = "https://your-host/mcp-bridge",
                        monospace = true,
                        cornerRadius = 12.dp,
                        containerColor = mcpFieldBg
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    DarkDropdownField(
                        label = "Protocol version",
                        selected = protocolVersion,
                        options = listOf("2024-11-05", "2025-03-26"),
                        onSelect = { protocolVersion = it },
                        monospace = true,
                        cornerRadius = 12.dp,
                        containerColor = mcpFieldBg
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    DarkTextField(
                        value = bearerToken,
                        onValueChange = { bearerToken = it },
                        label = "Bearer / OAuth token (optional, masked)",
                        placeholder = "Paste token",
                        isSecret = true,
                        monospace = true,
                        cornerRadius = 12.dp,
                        containerColor = mcpFieldBg
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    DarkTextField(
                        value = headersText,
                        onValueChange = { headersText = it },
                        label = "Headers (Name: value per line, or JSON)",
                        placeholder = "X-Custom-Header: value",
                        singleLine = false,
                        minLines = 3,
                        maxLines = 6,
                        monospace = true,
                        cornerRadius = 12.dp,
                        containerColor = mcpFieldBg
                    )
                    Spacer(modifier = Modifier.height(16.dp))

                    PrimaryPillButton(
                        text = "Add server",
                        onClick = {
                            if (name.isBlank()) return@PrimaryPillButton
                            val transportCode = when (transport) {
                                "SSE" -> "SSE"
                                "Stdio (via bridge)" -> "STDIO_BRIDGE"
                                else -> "STREAMABLE_HTTP"
                            }
                            onAddServer(
                                McpServerEntity(
                                    id = UUID.randomUUID().toString(),
                                    name = name.trim(),
                                    transport = transportCode,
                                    serverUrl = serverUrl.trim(),
                                    stdioCommand = stdioCommand.trim(),
                                    bridgeUrl = bridgeUrl.trim(),
                                    protocolVersion = protocolVersion,
                                    bearerToken = bearerToken.trim(),
                                    headersJson = headersText.trim()
                                )
                            )
                            name = ""
                            serverUrl = ""
                            stdioCommand = ""
                            bridgeUrl = ""
                            bearerToken = ""
                            headersText = ""
                        },
                        enabled = name.isNotBlank(),
                        testTag = "mcp_add_server_button"
                    )
                }
                Spacer(modifier = Modifier.height(20.dp))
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
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun McpServerItemCard(
    server: McpServerEntity,
    isTesting: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit
) {
    val semantic = MultiAgentThemeTokens.semantic
    val dotColor = when (server.connectionStatus) {
        "CONNECTED" -> semantic.green
        "FAILED" -> semantic.red
        else -> semantic.amber
    }

    DarkSurfaceCard(cornerRadius = 18.dp, contentPadding = PaddingValues(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                StatusDot(color = dotColor, size = 9.dp, pulsing = isTesting)
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = semantic.textPrimary
                    )
                    Text(
                        text = "${server.transport.replace('_', ' ')} · v${server.protocolVersion}",
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                        color = semantic.textSecondary
                    )
                }
            }
            Switch(
                checked = server.isEnabled,
                onCheckedChange = onToggleEnabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = semantic.userBubbleContent,
                    checkedTrackColor = semantic.userBubbleContainer
                )
            )
        }

        if (server.serverUrl.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = server.serverUrl,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                color = semantic.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (server.bearerToken.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Token: ••••••••${server.bearerToken.takeLast(4)}",
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                color = semantic.textTertiary
            )
        }
        if (server.connectionStatus == "CONNECTED") {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Connected (${server.discoveredToolsCount} tools)",
                style = MaterialTheme.typography.bodySmall,
                color = semantic.greenBright
            )
            if (server.discoveredToolsPreview.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    server.discoveredToolsPreview
                        .split(",")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .forEach { toolName ->
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (semantic.isDark) semantic.drawerContainer else semantic.inputContainer,
                                border = BorderStroke(1.dp, semantic.borderSubtle)
                            ) {
                                Text(
                                    text = toolName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = semantic.textPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                }
            }
        } else if (!server.lastError.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = server.lastError,
                style = MaterialTheme.typography.bodySmall,
                color = semantic.red
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            PrimaryPillButton(
                text = "Test",
                loading = isTesting,
                leadingIcon = Icons.Outlined.PlayCircle,
                onClick = onTest
            )
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(R.string.cd_delete_item),
                    tint = semantic.textSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
