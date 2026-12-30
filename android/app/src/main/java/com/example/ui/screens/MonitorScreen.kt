package com.example.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.testTag
import com.example.data.local.AgentEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ModelEntryEntity
import com.example.data.local.PipelineRunEntity
import com.example.data.local.TelemetryEventEntity
import com.example.data.local.EventLogEntity
import androidx.compose.foundation.clickable
import com.example.data.pipeline.RebalancerEngine
import com.example.ui.AppViewModel
import com.example.ui.components.AgentGlyph
import com.example.ui.components.DarkSurfaceCard
import com.example.ui.components.StatusDot
import com.example.ui.components.TopFloatingBar
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MultiAgentThemeTokens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val MonitorBlue = Color(0xFF60A5FA) // exact web .is-blue / .is-bot
private val MonitorLabelMuted = Color(0xFF71717A) // exact web #71717A

@Composable
fun MonitorScreen(
    agents: List<AgentEntity>,
    allModels: List<ModelEntryEntity>,
    allMessages: List<ChatMessageEntity>,
    telemetry: List<TelemetryEventEntity>,
    pipelineRuns: List<PipelineRunEntity> = emptyList(),
    eventLog: List<EventLogEntity> = emptyList(),
    onIntervention: (String) -> Unit = {},
    onOpenDrawer: () -> Unit,
    onOpenCall: () -> Unit
) {
    val semantic = MultiAgentThemeTokens.semantic
    val employeeCount = agents.count { !it.isLeader }
    val readyCount = agents.count { it.isReady }

    val apiCalls = remember(telemetry) {
        telemetry.filter { it.callType != "MODEL_LIST" }
    }
    val totalCalls = apiCalls.size
    val okPct = if (totalCalls == 0) 0 else (apiCalls.count { it.success } * 100 / totalCalls)
    val totalInTok = apiCalls.sumOf { it.promptTokens }
    val totalOutTok = apiCalls.sumOf { it.completionTokens }
    val totalTok = totalInTok + totalOutTok
    val delegatedEvents = apiCalls.filter { it.wasDelegated || it.callType == "DELEGATION" || it.callType == "PIPELINE_CARD" }
    val delegatedAssigned = delegatedEvents.size
    val delegatedDone = delegatedEvents.count { it.success }

    val totalRetries = apiCalls.sumOf { it.retryCount }
    val totalCacheHits = apiCalls.count { it.cacheHit }
    val totalPipelineRuns = pipelineRuns.size
    val latestRun = pipelineRuns.firstOrNull()
    val suggestions = remember(agents, allModels, telemetry, pipelineRuns) {
        RebalancerEngine.analyze(agents, allModels, telemetry, pipelineRuns)
    }

    val maxAgentTokens = remember(agents, apiCalls) {
        agents.maxOfOrNull { agent ->
            apiCalls.filter { it.agentId == agent.id }.sumOf { it.promptTokens + it.completionTokens }
        }?.coerceAtLeast(1) ?: 1
    }

    val listState = rememberLazyListState()
    val isScrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 4 }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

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
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "title") {
                Text(
                    text = "Monitor",
                    style = MaterialTheme.typography.headlineMedium,
                    color = semantic.textPrimary,
                    modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)
                )
            }

            // Exact web .delegation-strip
            item(key = "delegation_status") {
                DarkSurfaceCard(
                    containerColor = if (semantic.isDark) Color(0xFF0A0A0D) else semantic.cardContainer,
                    cornerRadius = 16.dp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Delegation",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = semantic.textSecondary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Leader coordinating $employeeCount employees",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.5.sp
                            ),
                            color = semantic.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Exact web .mon-tiles 2x2 KPI Grid
            item(key = "kpi_grid") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KpiTile(
                            label = "AGENTS READY",
                            value = "$readyCount / ${agents.size}",
                            modifier = Modifier.weight(1f)
                        )
                        KpiTile(
                            label = "API CALLS",
                            value = if (totalCalls == 0) "0 · —" else "$totalCalls · $okPct% ok",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KpiTile(
                            label = "TOKENS BURNED",
                            value = "${AppViewModel.formatCompactTokens(totalTok)} (${AppViewModel.formatCompactTokens(totalInTok)} in · ${AppViewModel.formatCompactTokens(totalOutTok)} out)",
                            modifier = Modifier.weight(1f)
                        )
                        KpiTile(
                            label = "TASKS BY MAIN",
                            value = "$delegatedAssigned assigned · $delegatedDone done",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Exact web .mon-flow 4-step pipeline + real Design 2+ pipeline metrics
            item(key = "pipeline") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        PipelineStep("You", "ask", isMain = false, modifier = Modifier.weight(1f))
                        Text("→", color = Color(0xFF52525B), fontSize = 12.sp)
                        PipelineStep("Main", "$delegatedAssigned assigned", isMain = true, modifier = Modifier.weight(1f))
                        Text("→", color = Color(0xFF52525B), fontSize = 12.sp)
                        PipelineStep("Employees", "$delegatedAssigned tasks", isMain = false, modifier = Modifier.weight(1f))
                        Text("→", color = Color(0xFF52525B), fontSize = 12.sp)
                        PipelineStep("Result", "$delegatedDone done", isMain = false, modifier = Modifier.weight(1f))
                    }

                    DarkSurfaceCard(
                        cornerRadius = 14.dp,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.height(54.dp).testTag("monitor_pipeline_summary_card")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            StatPair("$totalPipelineRuns", "pipelines", Modifier.weight(1f))
                            StatPair("${latestRun?.parallelPeak ?: 0}x", "peak parallel", Modifier.weight(1f))
                            StatPair("$totalRetries", "retries", Modifier.weight(1f))
                            StatPair("$totalCacheHits", "cache hits", Modifier.weight(1f))
                        }
                    }
                }
            }

            if (suggestions.isNotEmpty()) {
                item(key = "rebalancer_suggestions") {
                    DarkSurfaceCard(
                        cornerRadius = 16.dp,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier.testTag("monitor_rebalancer_card")
                    ) {
                        Text(
                            text = "Rebalancer suggestions (read-only)",
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                            color = semantic.amber
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        suggestions.forEachIndexed { idx, s ->
                            if (idx > 0) {
                                HorizontalDivider(
                                    color = semantic.borderSubtle,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            }
                            Text(
                                text = s.title,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = semantic.textPrimary
                            )
                            Text(
                                text = s.reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.textSecondary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = s.suggestedAction,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = semantic.textPrimary
                            )
                        }
                    }
                }
            }

            // Exact web .mon-card per-agent telemetry
            items(agents, key = { it.id }) { agent ->
                val agentCalls = apiCalls.filter { it.agentId == agent.id }
                val agentModels = allModels.filter { it.agentId == agent.id }
                val agentMsgs = allMessages.count { it.agentId == agent.id && it.senderType == "AGENT" }
                AgentTelemetryCard(
                    agent = agent,
                    calls = agentCalls,
                    models = agentModels,
                    chatMsgCount = agentMsgs,
                    delegatedAssignedGlobal = delegatedAssigned,
                    delegatedDoneGlobal = delegatedDone,
                    maxTokensAcrossTeam = maxAgentTokens
                )
            }

            // Live event timeline (append-only log, sequence IDs)
            item(key = "event_timeline") {
                DarkSurfaceCard(cornerRadius = 16.dp, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier.testTag("monitor_event_timeline")) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(text = "Live timeline", style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = semantic.textPrimary)
                        Text(text = "seq ${eventLog.firstOrNull()?.seq ?: 0} · live-local", style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp), color = semantic.textSecondary)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(text = "Pause", color = semantic.amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { onIntervention("pause") }.testTag("monitor_pause"))
                        Text(text = "Cancel run", color = Color(0xFFF87171), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { onIntervention("cancel") }.testTag("monitor_cancel"))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    if (eventLog.isEmpty()) {
                        Text(text = "No events yet. Every run, tool, MCP and intervention step will appear here live.",
                            style = MaterialTheme.typography.bodySmall, color = semantic.textSecondary)
                    } else {
                        eventLog.take(30).forEach { ev ->
                            Text(text = "#${ev.seq} ${ev.type} · ${ev.actor} ${ev.detail}".trim(),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp),
                                color = semantic.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(vertical = 2.dp))
                        }
                    }
                }
            }

            // Detailed Log + token cache (web parity)
            item(key = "detailed_log") {
                val cached = apiCalls.sumOf { it.cachedTokens }
                val uncached = (totalInTok - cached).coerceAtLeast(0)
                DarkSurfaceCard(cornerRadius = 16.dp, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier.testTag("monitor_detailed_log")) {
                    Text("Detailed Log", style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = semantic.textPrimary)
                    Text("Cached tokens: $cached · Uncached tokens: $uncached" +
                        if (totalInTok > 0) " · ${cached * 100 / totalInTok}% cached" else "",
                        style = MaterialTheme.typography.bodySmall, color = semantic.textSecondary)
                    Spacer(Modifier.height(6.dp))
                    // repeated-check flags
                    val repeats = eventLog.groupBy { it.actor + "|" + it.type + "|" + it.detail.take(60) }
                        .filter { it.value.size >= 3 }
                    repeats.forEach { (k, v) ->
                        Text("⚠ repeated check ×${v.size}: $k", style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp), color = semantic.amber)
                    }
                    eventLog.take(120).forEach { ev ->
                        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ev.createdAt))
                        Text("$time #${ev.seq} ${ev.actor} · ${ev.type} · ${ev.detail}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp),
                            color = semantic.textSecondary, modifier = Modifier.padding(vertical = 1.dp))
                    }
                    if (eventLog.isEmpty()) Text("No steps yet — every agent/tool/decision step will appear here, nothing hidden.",
                        style = MaterialTheme.typography.bodySmall, color = semantic.textSecondary)
                }
            }
            item { Spacer(modifier = Modifier.height(18.dp)) }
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
private fun KpiTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val semantic = MultiAgentThemeTokens.semantic
    DarkSurfaceCard(
        modifier = modifier.height(64.dp),
        cornerRadius = 14.dp,
        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                letterSpacing = 0.8.sp
            ),
            color = if (semantic.isDark) MonitorLabelMuted else semantic.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 16.sp
            ),
            color = semantic.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PipelineStep(
    title: String,
    subtitle: String,
    isMain: Boolean,
    modifier: Modifier = Modifier
) {
    val semantic = MultiAgentThemeTokens.semantic
    DarkSurfaceCard(
        modifier = modifier.height(48.dp),
        containerColor = semantic.inputContainer,
        borderColor = if (isMain) semantic.borderStrong else semantic.borderSubtle,
        cornerRadius = 12.dp,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = if (isMain && semantic.isDark) Color.White else semantic.textPrimary,
                maxLines = 1,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.5.sp),
                color = if (semantic.isDark) MonitorLabelMuted else semantic.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun AgentTelemetryCard(
    agent: AgentEntity,
    calls: List<TelemetryEventEntity>,
    models: List<ModelEntryEntity>,
    chatMsgCount: Int,
    delegatedAssignedGlobal: Int,
    delegatedDoneGlobal: Int,
    maxTokensAcrossTeam: Int
) {
    val semantic = MultiAgentThemeTokens.semantic
    val mutedNote = if (semantic.isDark) MonitorLabelMuted else semantic.textSecondary

    val totalCalls = calls.size
    val okCalls = calls.count { it.success }
    val efficiencyPct = if (totalCalls == 0) 0 else (okCalls * 100 / totalCalls)
    val tokIn = calls.sumOf { it.promptTokens }
    val tokOut = calls.sumOf { it.completionTokens }
    val tokTotal = tokIn + tokOut
    val avgReplyMs = if (totalCalls == 0) null else calls.map { it.latencyMs }.average().toLong()
    val workingModels = models.count { it.testStatus == "WORKING" }
    val totalModels = models.size
    val modelRatio = if (totalModels == 0) 0f else workingModels.toFloat() / totalModels.toFloat()

    val taskCalls = calls.filter { it.wasDelegated }
    val chatbotCalls = calls.count { it.viaChatbot }
    val selfPct = if (totalCalls == 0) 100 else ((totalCalls - chatbotCalls) * 100 / totalCalls)
    val botPct = 100 - selfPct

    val dotColor = when {
        agent.isReady -> semantic.green
        agent.isConfigured -> semantic.amber
        else -> semantic.red
    }

    val lastActiveLabel = agent.lastActiveAt?.let {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it))
    } ?: "never"

    DarkSurfaceCard(
        cornerRadius = 16.dp,
        contentPadding = PaddingValues(start = 13.dp, end = 13.dp, top = 10.dp, bottom = 10.dp)
    ) {
        // Header: icon aligned to name line (exact web .mon-head)
        Row(verticalAlignment = Alignment.Top) {
            Box(modifier = Modifier.padding(top = 1.dp)) {
                AgentGlyph(iconType = agent.iconType, tint = semantic.textPrimary, size = 18.dp)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = agent.name,
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                        color = if (semantic.isDark) Color.White else semantic.textPrimary
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    StatusDot(color = dotColor, size = 9.dp)
                }
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = "${if (agent.isLeader) "Leader — ${agent.name}" else agent.role} · ${agent.selectedModel.ifBlank { "not configured" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.textSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        val readyLine = when {
            agent.isReady -> "Ready — waiting for work · last active $lastActiveLabel"
            agent.isConfigured -> "Configured — not verified yet · last active $lastActiveLabel"
            else -> "Not configured — add API key & model in Settings"
        }
        Text(
            text = readyLine,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            ),
            color = if (semantic.isDark) Color(0xFFE4E4E7) else semantic.textPrimary
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Exact web .mon-bar-row bars (7dp height, #27272A track)
        TelemetryBarRow(
            label = "Efficiency",
            fraction = efficiencyPct / 100f,
            valueText = "$efficiencyPct%",
            barColor = semantic.green
        )
        Spacer(modifier = Modifier.height(5.dp))
        TelemetryBarRow(
            label = "Tokens",
            fraction = if (tokTotal == 0) 0f else (tokTotal.toFloat() / maxTokensAcrossTeam.toFloat()).coerceIn(0.05f, 1f),
            valueText = "${AppViewModel.formatCompactTokens(tokTotal)} burned",
            barColor = semantic.purple
        )
        Spacer(modifier = Modifier.height(5.dp))
        TelemetryBarRow(
            label = "Model tests",
            fraction = modelRatio,
            valueText = if (totalModels == 0) "0/0" else "$workingModels/$totalModels ok",
            barColor = semantic.amber
        )

        if (!agent.isLeader) {
            Spacer(modifier = Modifier.height(5.dp))
            TelemetryBarRow(
                label = "Chatbot link",
                fraction = if (agent.chatbotVerified) 1f else 0f,
                valueText = agent.chatbotLastStatus,
                barColor = MonitorBlue
            )
            Spacer(modifier = Modifier.height(9.dp))
            WorkSplitBarRow(
                selfPct = selfPct,
                botPct = botPct
            )
            if (agent.chatbotLink.isBlank()) {
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = "Chatbot bridge not set yet — tracked work runs directly via configured API endpoint.",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                    color = mutedNote
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = semantic.borderSubtle, thickness = 1.dp)
        Spacer(modifier = Modifier.height(7.dp))

        // Exact web .mon-nums (2 cols on compact phones <= 380dp, 4 cols on wider screens)
        val agentRetries = calls.sumOf { it.retryCount }
        val agentCacheHits = calls.count { it.cacheHit }
        val stats = listOf(
            "$totalCalls" to "calls",
            AppViewModel.formatLatency(avgReplyMs) to "avg reply",
            (if (agent.isLeader) "$delegatedAssignedGlobal" else "${taskCalls.size}") to
                (if (agent.isLeader) "assigned" else "tasks"),
            (if (agent.isLeader) "$delegatedDoneGlobal" else AppViewModel.formatLatency(
                if (taskCalls.isEmpty()) null else taskCalls.map { it.latencyMs }.average().toLong()
            )) to (if (agent.isLeader) "team done" else "avg task"),
            AppViewModel.formatCompactTokens(tokIn) to "tok in",
            AppViewModel.formatCompactTokens(tokOut) to "tok out",
            "$agentRetries" to "retries",
            "$agentCacheHits" to "cache hits",
            "$chatMsgCount" to "chat msgs",
            AppViewModel.formatLatency(agent.lastPingLatencyMs) to "last ping"
        )

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val cols = if (maxWidth <= 380.dp) 2 else 4
            val rows = stats.chunked(cols)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rows.forEach { rowItems ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        rowItems.forEach { (value, label) ->
                            StatPair(
                                value = value,
                                label = label,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryBarRow(
    label: String,
    fraction: Float,
    valueText: String,
    barColor: Color
) {
    val semantic = MultiAgentThemeTokens.semantic
    val animatedFraction by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 400),
        label = "bar_$label"
    )
    val trackColor = if (semantic.isDark) semantic.borderSubtle else semantic.trackBackground

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
            color = semantic.textSecondary,
            modifier = Modifier.width(74.dp)
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(7.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(color = trackColor, size = size, cornerRadius = radius)
                if (animatedFraction > 0f) {
                    val fillW = (size.width * animatedFraction).coerceAtLeast(size.height)
                    drawRoundRect(
                        color = barColor,
                        size = Size(fillW.coerceAtMost(size.width), size.height),
                        cornerRadius = radius
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = valueText,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp),
            color = if (semantic.isDark) Color(0xFFE4E4E7) else semantic.textPrimary,
            textAlign = TextAlign.End,
            modifier = Modifier.width(84.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun WorkSplitBarRow(
    selfPct: Int,
    botPct: Int
) {
    val semantic = MultiAgentThemeTokens.semantic
    val trackColor = if (semantic.isDark) semantic.borderSubtle else semantic.trackBackground
    val selfColor = if (semantic.isDark) Color.White else semantic.textPrimary

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Work split",
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
            color = semantic.textSecondary,
            modifier = Modifier.width(74.dp)
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(7.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(color = trackColor, size = size, cornerRadius = radius)
                val selfW = size.width * (selfPct / 100f).coerceIn(0f, 1f)
                val botW = size.width * (botPct / 100f).coerceIn(0f, 1f)
                if (selfW > 0f) {
                    drawRoundRect(
                        color = selfColor,
                        size = Size(selfW, size.height),
                        cornerRadius = radius
                    )
                }
                if (botW > 0f) {
                    drawRoundRect(
                        color = MonitorBlue,
                        topLeft = Offset(selfW, 0f),
                        size = Size(botW, size.height),
                        cornerRadius = radius
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "$selfPct% · $botPct%",
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp),
            color = if (semantic.isDark) Color(0xFFE4E4E7) else semantic.textPrimary,
            textAlign = TextAlign.End,
            modifier = Modifier.width(84.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun StatPair(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    val semantic = MultiAgentThemeTokens.semantic
    Column(modifier = modifier) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.5.sp
            ),
            color = if (semantic.isDark) Color.White else semantic.textPrimary
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.5.sp),
            color = if (semantic.isDark) MonitorLabelMuted else semantic.textSecondary
        )
    }
}
