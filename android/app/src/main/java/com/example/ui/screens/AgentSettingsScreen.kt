package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.AgentEntity
import com.example.data.local.ModelEntryEntity
import com.example.data.network.ProviderPresets
import com.example.ui.AppViewModel
import com.example.ui.components.CircularActionButton
import com.example.ui.components.DarkDropdownField
import com.example.ui.components.DarkSurfaceCard
import com.example.ui.components.DarkTextField
import com.example.ui.components.OutlinedPillButton
import com.example.ui.components.PrimaryPillButton
import com.example.ui.components.TickCircleBadge
import com.example.ui.components.TopFloatingBar
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MultiAgentThemeTokens

private enum class ModelFilterMode(val label: String) {
    ALL("All models"),
    WORKING("Working only"),
    FAILED("Failed only"),
    VISION("Vision capable")
}

@Composable
fun AgentSettingsScreen(
    agent: AgentEntity,
    models: List<ModelEntryEntity>,
    isFetchingModels: Boolean,
    isBatchTesting: Boolean,
    batchElapsedSeconds: Int,
    isInsecureUrl: (String) -> Boolean,
    onBack: () -> Unit,
    onOpenCall: () -> Unit,
    onRefreshModels: (AgentEntity) -> Unit,
    onStartOrStopBatchTest: (AgentEntity, List<ModelEntryEntity>) -> Unit,
    onSave: (AgentEntity) -> Unit
) {
    val semantic = MultiAgentThemeTokens.semantic

    var name by remember(agent.id) { mutableStateOf(agent.name) }
    var role by remember(agent.id) { mutableStateOf(agent.role) }
    var provider by remember(agent.id) { mutableStateOf(agent.provider) }
    var apiKey by remember(agent.id) { mutableStateOf(agent.apiKey) }
    var selectedModel by remember(agent.id) { mutableStateOf(agent.selectedModel) }
    var baseUrl by remember(agent.id) { mutableStateOf(agent.baseUrl) }
    var thinkingEffort by remember(agent.id) { mutableStateOf(agent.thinkingEffort) }
    var persona by remember(agent.id) { mutableStateOf(agent.persona) }
    var customContext by remember(agent.id) { mutableStateOf(agent.customContext) }

    var manualModelEntry by remember(agent.id) { mutableStateOf(models.isEmpty()) }
    var searchQuery by remember(agent.id) { mutableStateOf("") }
    var filterMode by remember(agent.id) { mutableStateOf(ModelFilterMode.ALL) }
    var showFilterMenu by remember { mutableStateOf(false) }

    val expandedGroups = remember {
        mutableStateMapOf(
            "Fast everyday" to true,
            "Light & cheap" to false,
            "Best overall" to false
        )
    }

    fun buildDraft(): AgentEntity = agent.copy(
        name = name.trim().ifBlank { agent.name },
        role = role.trim().ifBlank { agent.role },
        provider = provider.trim(),
        apiKey = apiKey.trim(),
        selectedModel = selectedModel.trim(),
        baseUrl = baseUrl.trim(),
        thinkingEffort = thinkingEffort,
        persona = if (role.equals("Leader", ignoreCase = true)) "" else persona.trim(),
        customContext = if (role.equals("Leader", ignoreCase = true)) "" else customContext.trim()
    )

    val providerOptions = remember { ProviderPresets.knownProviders.map { it.name } }
    val isUnknownProvider = !ProviderPresets.isKnownProviderName(provider)

    val filteredModels = remember(models, searchQuery, filterMode) {
        models.filter { m ->
            val matchesQuery = searchQuery.isBlank() ||
                m.modelId.contains(searchQuery, ignoreCase = true) ||
                m.description.contains(searchQuery, ignoreCase = true)
            val matchesFilter = when (filterMode) {
                ModelFilterMode.ALL -> true
                ModelFilterMode.WORKING -> m.testStatus == "WORKING"
                ModelFilterMode.FAILED -> m.testStatus == "FAILED" || m.testStatus == "TIMEOUT"
                ModelFilterMode.VISION -> m.supportsVision
            }
            matchesQuery && matchesFilter
        }
    }

    val workingModels = remember(models) { models.filter { it.testStatus == "WORKING" } }
    val failedCount = remember(models) { models.count { it.testStatus == "FAILED" || it.testStatus == "TIMEOUT" } }
    val hasAnyTests = remember(models) { models.any { it.testStatus != "UNTESTED" } }
    val fastestModel = remember(workingModels) { workingModels.minByOrNull { it.latencyMs ?: Long.MAX_VALUE } }
    val bestOverallModel = remember(workingModels) {
        workingModels.filter { it.category == "Best overall" }.minByOrNull { it.latencyMs ?: Long.MAX_VALUE }
            ?: workingModels.firstOrNull()
    }

    val groupedModels = remember(filteredModels) {
        val order = listOf("Fast everyday", "Light & cheap", "Best overall")
        filteredModels.groupBy { it.category }
            .entries
            .sortedBy { order.indexOf(it.key).let { idx -> if (idx == -1) 99 else idx } }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .imePadding()
    ) {
        TopFloatingBar(
            showBack = true,
            onLeftClick = onBack,
            onCallClick = onOpenCall
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .widthIn(max = 720.dp)
                .align(Alignment.CenterHorizontally),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            item(key = "header") {
                Column(modifier = Modifier.padding(top = 4.dp)) {
                    Text(
                        text = "$name — Settings",
                        style = MaterialTheme.typography.headlineMedium,
                        color = semantic.textPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${role} Settings · ${if (agent.chatbotLink.isBlank()) "No chatbot link" else agent.chatbotLastStatus}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = semantic.textSecondary
                    )
                }
            }

            // Agent setup section title
            item(key = "setup_title") {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    Text(
                        text = "Agent setup",
                        style = MaterialTheme.typography.titleLarge,
                        color = semantic.textPrimary
                    )
                    Text(
                        text = "$name · $provider",
                        style = MaterialTheme.typography.bodyMedium,
                        color = semantic.textSecondary
                    )
                }
            }

            // Name & Role
            item(key = "name_role") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DarkTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = "Name",
                        placeholder = "Main Agent",
                        modifier = Modifier.weight(1f),
                        testTag = "settings_name_input"
                    )
                    DarkDropdownField(
                        label = "Role",
                        selected = role,
                        options = listOf("Leader", "Employee"),
                        onSelect = { role = it },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Provider & API key
            item(key = "provider_key") {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        DarkDropdownField(
                            label = "Provider",
                            selected = provider,
                            options = providerOptions,
                            onSelect = { chosen ->
                                provider = chosen
                                val preset = ProviderPresets.findByName(chosen)
                                if (preset != null && preset.defaultBaseUrl.isNotBlank()) {
                                    baseUrl = preset.defaultBaseUrl
                                }
                            },
                            modifier = Modifier.weight(1f),
                            testTag = "settings_provider_dropdown"
                        )
                        DarkTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = "API key",
                            placeholder = "sk-...",
                            isSecret = true,
                            monospace = true,
                            modifier = Modifier.weight(1f),
                            testTag = "settings_api_key_input"
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Models load below when you tap refresh.",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.textSecondary
                    )
                }
            }

            // Amber notice for custom/unknown provider (matches screenshot 6)
            if (isUnknownProvider) {
                item(key = "unknown_provider_notice") {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = semantic.amberContainer,
                        border = BorderStroke(1.dp, semantic.amber.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Unknown provider name — treated as any OpenAI-compatible API. Fill the Base URL below, paste the key, and models still load automatically.",
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                            color = semantic.amber,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }

            // Model selector + Refresh + Test All play button
            item(key = "model_controls") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Model",
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp),
                        color = semantic.textSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (manualModelEntry || models.isEmpty()) {
                            DarkTextField(
                                value = selectedModel,
                                onValueChange = { selectedModel = it },
                                placeholder = "e.g. gpt-4o-mini",
                                monospace = true,
                                modifier = Modifier.weight(1f),
                                testTag = "settings_model_manual_input"
                            )
                        } else {
                            DarkDropdownField(
                                label = null,
                                selected = selectedModel,
                                options = models.map { it.modelId },
                                onSelect = { selectedModel = it },
                                monospace = true,
                                modifier = Modifier.weight(1f),
                                testTag = "settings_model_dropdown"
                            )
                        }

                        CircularActionButton(
                            icon = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.cd_refresh_models),
                            onClick = { onRefreshModels(buildDraft()) },
                            testTag = "settings_refresh_models_button"
                        )
                        CircularActionButton(
                            icon = if (isBatchTesting) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                            contentDescription = stringResource(
                                if (isBatchTesting) R.string.cd_stop_testing else R.string.cd_test_all_models
                            ),
                            onClick = { onStartOrStopBatchTest(buildDraft(), models) },
                            badgeText = if (models.isNotEmpty() && !isBatchTesting) models.size.toString() else null,
                            testTag = "settings_test_all_models_button"
                        )
                    }

                    // Status counts + manual toggle link
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (hasAnyTests) {
                            Text(
                                text = buildAnnotatedString {
                                    withStyle(SpanStyle(color = semantic.green, fontWeight = FontWeight.SemiBold)) {
                                        append("${workingModels.size} working")
                                    }
                                    withStyle(SpanStyle(color = semantic.textSecondary)) { append(", ") }
                                    withStyle(SpanStyle(color = semantic.red, fontWeight = FontWeight.SemiBold)) {
                                        append("$failedCount failed.")
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else if (isFetchingModels) {
                            Text(
                                text = "Loading models from endpoint…",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.textSecondary
                            )
                        }

                        Text(
                            text = if (manualModelEntry) "Pick from list" else "Type manually instead",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = semantic.amber,
                                fontWeight = FontWeight.Medium,
                                textDecoration = TextDecoration.Underline
                            ),
                            modifier = Modifier
                                .clickable { manualModelEntry = !manualModelEntry }
                                .padding(vertical = 4.dp)
                        )
                    }

                    Text(
                        text = "Test icon pings every model, 6 at a time · each max 1:30 then auto-stops (timed out, separate from 404/429/503) · tap a model to select it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.textSecondary
                    )
                }
            }

            // Timer & counts bar (shown during/after tests)
            if (isBatchTesting || hasAnyTests) {
                item(key = "batch_timer") {
                    val mins = batchElapsedSeconds / 60
                    val secs = batchElapsedSeconds % 60
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Timer,
                            contentDescription = null,
                            tint = semantic.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "$mins:${secs.toString().padStart(2, '0')}",
                            style = MaterialTheme.typography.labelMedium,
                            color = semantic.textPrimary
                        )
                        Text(
                            text = "${workingModels.size} working · $failedCount failed",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = semantic.textPrimary
                        )
                    }
                }
            }

            // Best overall & Fastest reply highlight cards
            if (workingModels.isNotEmpty()) {
                item(key = "highlights") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        bestOverallModel?.let { best ->
                            HighlightModelCard(
                                label = "Best overall · Best for coding",
                                modelId = best.modelId,
                                latencyMs = best.latencyMs,
                                isSelected = selectedModel == best.modelId,
                                onClick = { selectedModel = best.modelId },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        fastestModel?.let { fast ->
                            HighlightModelCard(
                                label = "Fastest reply",
                                modelId = fast.modelId,
                                latencyMs = fast.latencyMs,
                                isSelected = selectedModel == fast.modelId,
                                onClick = { selectedModel = fast.modelId },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Search models + filter + working-only check
            if (models.isNotEmpty()) {
                item(key = "search_bar") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DarkTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = "Search models",
                            modifier = Modifier.weight(1f),
                            testTag = "settings_search_models_input"
                        )
                        Box {
                            CircularActionButton(
                                icon = Icons.Outlined.FilterAlt,
                                contentDescription = stringResource(R.string.cd_filter_models),
                                onClick = { showFilterMenu = true },
                                borderColor = if (filterMode != ModelFilterMode.ALL) semantic.amber else semantic.borderSubtle
                            )
                            DropdownMenu(
                                expanded = showFilterMenu,
                                onDismissRequest = { showFilterMenu = false },
                                containerColor = semantic.inputContainer
                            ) {
                                ModelFilterMode.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = mode.label,
                                                color = if (filterMode == mode) semantic.amber else semantic.textPrimary
                                            )
                                        },
                                        onClick = {
                                            filterMode = mode
                                            showFilterMenu = false
                                        }
                                    )
                                }
                            }
                        }
                        CircularActionButton(
                            icon = Icons.Rounded.Check,
                            contentDescription = stringResource(R.string.cd_toggle_working_only),
                            onClick = {
                                filterMode = if (filterMode == ModelFilterMode.WORKING) {
                                    ModelFilterMode.ALL
                                } else ModelFilterMode.WORKING
                            },
                            containerColor = if (filterMode == ModelFilterMode.WORKING) semantic.greenContainer else semantic.inputContainer,
                            contentColor = if (filterMode == ModelFilterMode.WORKING) semantic.green else semantic.textPrimary,
                            borderColor = if (filterMode == ModelFilterMode.WORKING) semantic.green else semantic.borderSubtle
                        )
                    }
                }
            }

            // Model list: flat "not tested" pills (screenshot 8) before testing, grouped cards after (screenshot 6)
            if (models.isEmpty()) {
                item(key = "no_models_hint") {
                    DarkSurfaceCard(cornerRadius = 16.dp, contentPadding = PaddingValues(16.dp)) {
                        Text(
                            text = "No cached models yet. Paste your Base URL & API key and tap Refresh, or type a model ID manually.",
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.textSecondary
                        )
                    }
                }
            } else if (!hasAnyTests) {
                items(filteredModels, key = { it.modelId }) { model ->
                    val isSelected = model.modelId == selectedModel
                    Surface(
                        onClick = { selectedModel = model.modelId },
                        shape = RoundedCornerShape(14.dp),
                        color = semantic.cardContainer,
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) semantic.amber else semantic.borderSubtle
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = model.modelId,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = semantic.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Text(
                                text = "not tested",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.textSecondary
                            )
                        }
                    }
                }
            } else {
                groupedModels.forEach { (category, catModels) ->
                    item(key = "group_$category") {
                        val isExpanded = expandedGroups[category] ?: false
                        val catWorking = catModels.count { it.testStatus == "WORKING" }
                        val catFailed = catModels.count { it.testStatus == "FAILED" || it.testStatus == "TIMEOUT" }
                        val catIcon = when (category) {
                            "Light & cheap" -> Icons.Outlined.Eco
                            "Best overall" -> Icons.Outlined.WorkspacePremium
                            else -> Icons.Outlined.Bolt
                        }

                        DarkSurfaceCard(
                            cornerRadius = 18.dp,
                            contentPadding = PaddingValues(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { expandedGroups[category] = !isExpanded }
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = semantic.inputContainer,
                                        border = BorderStroke(1.dp, semantic.borderSubtle),
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = catIcon,
                                                contentDescription = null,
                                                tint = semantic.amber,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = category,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = semantic.textPrimary
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (semantic.isDark) Color(0xFF0A0A0D) else semantic.inputContainer,
                                        border = BorderStroke(1.dp, semantic.borderSubtle)
                                    ) {
                                        Text(
                                            text = "✓ $catWorking · × $catFailed",
                                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                            color = semantic.textSecondary,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(9.dp),
                                        color = semantic.inputContainer,
                                        border = BorderStroke(1.dp, semantic.borderSubtle),
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (isExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = null,
                                                tint = semantic.textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            AnimatedVisibility(visible = isExpanded) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(top = 8.dp)
                                ) {
                                    catModels
                                        .sortedWith(compareBy({ it.testStatus != "WORKING" }, { it.latencyMs ?: Long.MAX_VALUE }))
                                        .forEach { model ->
                                            GroupedModelCard(
                                                model = model,
                                                isSelected = model.modelId == selectedModel,
                                                isFastest = model.modelId == fastestModel?.modelId,
                                                onClick = { selectedModel = model.modelId }
                                            )
                                        }
                                }
                            }
                        }
                    }
                }
            }

            // Base URL (auto-filled)
            item(key = "base_url") {
                val insecure = baseUrl.isNotBlank() && isInsecureUrl(baseUrl)
                Column(modifier = Modifier.padding(top = 6.dp)) {
                    DarkTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = "Base URL (auto-filled)",
                        placeholder = "https://api.openai.com/v1",
                        monospace = true,
                        testTag = "settings_base_url_input"
                    )
                    if (insecure) {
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
                                text = "Warning: plain HTTP sends API keys unencrypted. Prefer HTTPS.",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.amber
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Only change this if your provider uses a custom endpoint.",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.textSecondary
                    )
                }
            }

            // Thinking effort
            item(key = "thinking_effort") {
                DarkDropdownField(
                    label = "Thinking effort",
                    selected = thinkingEffort,
                    options = listOf("Low", "Medium", "High"),
                    onSelect = { thinkingEffort = it }
                )
            }

            if (!role.equals("Leader", ignoreCase = true)) {
                item(key = "employee_persona_context") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        DarkTextField(
                            value = persona,
                            onValueChange = { persona = it },
                            label = "Persona",
                            placeholder = "e.g. Concise backend reviewer focused on edge cases",
                            singleLine = false,
                            minLines = 2,
                            testTag = "settings_persona_input"
                        )
                        DarkTextField(
                            value = customContext,
                            onValueChange = { customContext = it },
                            label = "Context",
                            placeholder = "Domain notes, schemas, or project context for this employee",
                            singleLine = false,
                            minLines = 2,
                            testTag = "settings_context_input"
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            } else {
                item(key = "leader_bottom_spacer") {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }

        // Clean bottom Cancel / Save agent row (no heavy black bar / divider matching web .sheet-actions-fixed)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedPillButton(
                text = "Cancel",
                onClick = onBack,
                modifier = Modifier.weight(1f),
                testTag = "settings_cancel_button"
            )
            PrimaryPillButton(
                text = "Save agent",
                leadingIcon = Icons.Rounded.Check,
                onClick = { onSave(buildDraft()) },
                modifier = Modifier.weight(1.45f),
                testTag = "settings_save_button"
            )
        }
    }
}

@Composable
private fun HighlightModelCard(
    label: String,
    modelId: String,
    latencyMs: Long?,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = MultiAgentThemeTokens.semantic
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = semantic.cardContainer,
        border = BorderStroke(1.dp, if (isSelected) semantic.amber else semantic.borderSubtle),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = semantic.textPrimary,
                maxLines = 2
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = modelId,
                style = MaterialTheme.typography.labelMedium,
                color = semantic.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = AppViewModel.formatLatency(latencyMs),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = semantic.green
            )
        }
    }
}

@Composable
private fun GroupedModelCard(
    model: ModelEntryEntity,
    isSelected: Boolean,
    isFastest: Boolean,
    onClick: () -> Unit
) {
    val semantic = MultiAgentThemeTokens.semantic
    val borderColor = if (isSelected) semantic.amber else semantic.borderSubtle
    val bgColor = if (isSelected) semantic.amber.copy(alpha = 0.08f) else semantic.inputContainer

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = model.modelId,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        ),
                        color = semantic.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isSelected) {
                        StatusBadge("SELECTED", semantic.amber, semantic.amberContainer)
                    } else if (isFastest) {
                        StatusBadge("FASTEST", semantic.green, semantic.greenContainer)
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusBadge(
                        text = model.category.uppercase(),
                        textColor = semantic.amber,
                        bgColor = Color.Transparent,
                        borderColor = semantic.amber.copy(alpha = 0.55f)
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (model.testStatus == "FAILED" || model.testStatus == "TIMEOUT") {
                        "Error: ${model.errorCode ?: model.testStatus}"
                    } else model.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (model.testStatus == "FAILED" || model.testStatus == "TIMEOUT") semantic.red else semantic.textSecondary
                )
            }

            Spacer(modifier = Modifier.width(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (model.latencyMs != null) {
                    Text(
                        text = AppViewModel.formatLatency(model.latencyMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (model.testStatus == "WORKING") semantic.green else semantic.red
                    )
                }
                when (model.testStatus) {
                    "WORKING" -> TickCircleBadge(
                        passed = true,
                        contentDescription = "Working"
                    )
                    "FAILED", "TIMEOUT" -> TickCircleBadge(
                        passed = false,
                        contentDescription = "Failed"
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(
    text: String,
    textColor: Color,
    bgColor: Color,
    borderColor: Color = textColor.copy(alpha = 0.45f)
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.6.sp),
            color = textColor,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}
