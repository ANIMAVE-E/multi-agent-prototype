package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.network.WorkspaceClient
import com.example.ui.components.DarkSurfaceCard
import com.example.ui.components.TopFloatingBar
import com.example.ui.theme.MultiAgentThemeTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** VM section (web parity): live metrics, bridge ping, active runs, GitHub clone status. */
@Composable
fun VmScreen(workspaceUrl: String, workspaceToken: String, onOpenDrawer: () -> Unit, onOpenCall: () -> Unit) {
    val semantic = MultiAgentThemeTokens.semantic
    var metrics by remember { mutableStateOf<JSONObject?>(null) }
    var ping by remember { mutableStateOf<Long?>(null) }
    var runs by remember { mutableStateOf<List<String>>(emptyList()) }
    var repoLink by remember { mutableStateOf("") }
    var cloneStatus by remember { mutableStateOf("") }
    val client = remember { WorkspaceClient() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(workspaceUrl, workspaceToken) {
        while (true) {
            if (workspaceUrl.isNotBlank() && workspaceToken.isNotBlank()) {
                metrics = client.metrics(workspaceUrl, workspaceToken)
                ping = client.pingMs(workspaceUrl, workspaceToken)
                val r = client.activeRuns(workspaceUrl, workspaceToken)
                val arr = r.optJSONArray("active")
                runs = if (arr == null) emptyList() else (0 until arr.length()).map {
                    val o = arr.optJSONObject(it); "${o?.optString("id")} · ${o?.optString("status")} · seq ${o?.optLong("seq")}"
                }
            }
            delay(5000)
        }
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 84.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("VM", style = MaterialTheme.typography.headlineMedium, color = semantic.textPrimary) }
            item {
                DarkSurfaceCard {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (workspaceUrl.isBlank()) Text("Workspace not connected. Leader Settings → Workspace.", color = semantic.textSecondary)
                        else {
                            Text("Bridge ping: ${ping?.let { if (it < 0) "unreachable" else "$it ms" } ?: "…"}", color = semantic.textPrimary)
                            val m = metrics
                            if (m == null || !m.optBoolean("success", true)) Text(m?.optString("error") ?: "Loading metrics…", color = semantic.textSecondary)
                            else listOf("cpu", "memory", "disk", "network", "gpu", "uptime", "load").forEach { k ->
                                if (m.has(k)) Text("$k: ${m.opt(k).toString().take(180)}", color = semantic.textSecondary)
                            }
                        }
                    }
                }
            }
            item { Text("Active runs", style = MaterialTheme.typography.titleMedium, color = semantic.textPrimary) }
            if (runs.isEmpty()) item { Text("No active backend runs.", color = semantic.textSecondary) }
            items(runs) { DarkSurfaceCard { Text(it, Modifier.padding(12.dp), color = semantic.textPrimary) } }
            item { Text("GitHub", style = MaterialTheme.typography.titleMedium, color = semantic.textPrimary) }
            item {
                DarkSurfaceCard { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("◉ GitHub — paste a repository link to clone it to the VM. Agents then work in that connected repo and push/pull themselves.", color = semantic.textSecondary)
                    OutlinedTextField(repoLink, { repoLink = it }, label = { Text("https://github.com/owner/repo") }, modifier = Modifier.fillMaxWidth())
                    Button(onClick = {
                        cloneStatus = "Cloning…"
                        scope.launch { val r = client.githubClone(workspaceUrl, workspaceToken, repoLink)
                            cloneStatus = if (r.optBoolean("success")) "Cloned: " + r.optString("projectId").ifBlank { repoLink } else r.optString("error").ifBlank { "Clone failed" } }
                    }, enabled = repoLink.isNotBlank() && workspaceUrl.isNotBlank()) { Text("Clone to VM") }
                    if (cloneStatus.isNotBlank()) Text(cloneStatus, color = semantic.textPrimary)
                } }
            }
        }
        TopFloatingBar(showBack = false, onLeftClick = onOpenDrawer, onCallClick = onOpenCall)
    }
}

