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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.ui.components.DarkSurfaceCard
import com.example.ui.components.TopFloatingBar
import com.example.ui.theme.MultiAgentThemeTokens

@Composable
fun GuideScreen(
    onOpenDrawer: () -> Unit,
    onOpenCall: () -> Unit
) {
    val semantic = MultiAgentThemeTokens.semantic
    val steps = listOf(
        "Endpoint setup" to "Visit Employees and open the gear button for any agent. Choose a preset provider or Custom OpenAI-compatible, paste your Base URL and API key, then tap Refresh to fetch available models.",
        "Model benchmarks and delegation" to "Tap the play icon in Agent Settings to ping models six at a time and surface the fastest and best working options. Ready employees can receive delegated sub-tasks directly from the Main Agent during Chat.",
        "Remote MCP connectors" to "Use a preset template, paste an mcpServers JSON snippet, or fill out the custom form under MCP. Tap Test to run a live initialize and tools/list check over Streamable HTTP or SSE.",
        "Real-time telemetry" to "Monitor summarizes every live ping, chat request, and delegated call recorded on device—tracking readiness, latency, token totals, and model coverage without placeholder numbers.",
        "Device-local storage and theme" to "Keys, tokens, threads, and logs remain strictly inside local device storage with cloud backups disabled. Switch between dark mode and light mode from the navigation drawer."
    )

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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Exact web #howto single card containing numbered white-circle steps
            item(key = "howto_card") {
                DarkSurfaceCard(
                    cornerRadius = 16.dp,
                    contentPadding = PaddingValues(16.dp)
                ) {
                    Text(
                        text = "Guide",
                        style = MaterialTheme.typography.headlineSmall,
                        color = semantic.textPrimary
                    )
                    Spacer(modifier = Modifier.height(16.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        steps.forEachIndexed { index, (title, body) ->
                            GuideStepRow(
                                number = index + 1,
                                title = title,
                                body = body
                            )
                        }
                    }
                }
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
}

@Composable
private fun GuideStepRow(
    number: Int,
    title: String,
    body: String
) {
    val semantic = MultiAgentThemeTokens.semantic
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (semantic.isDark) Color.White else semantic.textPrimary)
            ) {
                Text(
                    text = number.toString(),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = if (semantic.isDark) Color.Black else Color.White
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                ),
                color = semantic.textPrimary,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 12.sp,
                lineHeight = 16.sp
            ),
            color = semantic.textSecondary,
            modifier = Modifier.padding(start = 40.dp)
        )
    }
}
