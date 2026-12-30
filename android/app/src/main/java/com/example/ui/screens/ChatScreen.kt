package com.example.ui.screens

import android.net.Uri
import android.view.MotionEvent
import android.webkit.WebView
import android.webkit.WebViewClient
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import com.example.data.repository.MermaidDiagram
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.R
import com.example.data.local.AgentEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ModelEntryEntity
import com.example.ui.AppViewModel
import com.example.ui.components.AgentGlyph
import com.example.ui.components.FormattedMarkdownText
import com.example.ui.components.OutlinedPillButton
import com.example.ui.components.PrimaryPillButton
import com.example.ui.components.TopFloatingBar
import com.example.ui.theme.ComposerContextPurple
import com.example.ui.theme.ComposerSendDisabled
import com.example.ui.theme.ComposerSendDisabledText
import com.example.ui.theme.ComposerSendEnabled
import com.example.ui.theme.ComposerSendEnabledText
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MultiAgentThemeTokens
import kotlin.math.PI
import kotlin.math.sin

internal fun computeTopPickerModels(
    agent: AgentEntity?,
    agentModels: List<ModelEntryEntity>
): List<ModelEntryEntity> {
    if (agent == null) return emptyList()
    val ordered = linkedMapOf<String, ModelEntryEntity>()
    val current = agent.selectedModel.trim()

    // 1. User-pinned multi-models
    agentModels.filter { it.inPicker }
        .sortedWith(compareBy({ it.modelId != current }, { it.testStatus != "WORKING" }, { it.latencyMs ?: Long.MAX_VALUE }))
        .forEach { ordered.putIfAbsent(it.modelId, it) }

    // 2. Currently active model on agent
    if (current.isNotBlank() && !ordered.containsKey(current)) {
        val existing = agentModels.firstOrNull { it.modelId == current }
            ?: ModelEntryEntity(agentId = agent.id, modelId = current, category = "Fast everyday")
        ordered.putIfAbsent(current, existing)
    }

    // 3. Working models (fastest first)
    agentModels.filter { it.testStatus == "WORKING" }
        .sortedBy { it.latencyMs ?: Long.MAX_VALUE }
        .forEach { ordered.putIfAbsent(it.modelId, it) }

    // 4. Remaining cached models
    agentModels.forEach { ordered.putIfAbsent(it.modelId, it) }

    // ALL user-selected (pinned) models must show; top-4 only fills when fewer pinned.
    val pinnedCount = agentModels.count { it.inPicker }
    return ordered.values.take(maxOf(4, pinnedCount))
}

/** Real context usage for the send ring: latest prompt tokens if the provider
 * reported them, else a chars/4 estimate of the thread + draft. Window size
 * is estimated from the model name. Returns 0f..1f. */
internal fun contextUsageFraction(messages: List<ChatMessageEntity>, draft: String, modelId: String): Float {
    val window = when {
        modelId.contains("1m", true) || modelId.contains("gemini", true) -> 1_000_000
        modelId.contains("claude", true) -> 200_000
        else -> 128_000
    }
    val reported = messages.lastOrNull { it.promptTokens > 0 }?.promptTokens ?: 0
    val estimated = (messages.sumOf { it.content.length } + draft.length) / 4
    val used = maxOf(reported, estimated)
    return (used.toFloat() / window.toFloat()).coerceIn(0f, 1f)
}


internal data class CodeBlock(val language: String, val code: String)

/** Extract fenced code blocks from a chat reply. Tolerates no newline after
 * the fence language and an unclosed final fence (common model output).
 * Falls back to raw unfenced HTML / React component code so a web page
 * reply always becomes a preview card. */
internal fun extractCodeBlocks(content: String): List<CodeBlock> {
    val regex = Regex("(?s)```([A-Za-z0-9+#.-]*)[ \\t]*\\n?(.*?)(?:```|\\z)")
    val fenced = regex.findAll(content).map { CodeBlock(it.groupValues[1].lowercase(), it.groupValues[2].trim()) }
        .filter { it.code.isNotBlank() && it.language !in setOf("mermaid", "mmd") }.toList()
    if (fenced.isNotEmpty()) return fenced
    val raw = rawWebCode(content) ?: return emptyList()
    return listOf(raw)
}

/** Raw (unfenced) web page code in a reply, or null. */
internal fun rawWebCode(content: String): CodeBlock? {
    val lower = content.lowercase()
    val htmlIdx = listOf("<!doctype html", "<html").map { lower.indexOf(it) }.filter { it >= 0 }.minOrNull()
    if (htmlIdx != null) return CodeBlock("html", content.substring(htmlIdx).trim())
    val looksReact = (lower.contains("export default") || lower.contains("function app") ||
        lower.contains("const app") || lower.contains("return (") || lower.contains("return <")) &&
        Regex("<(div|main|section|header|h1|button)[\\s>]").containsMatchIn(content)
    if (looksReact) {
        val start = listOf("import ", "export ", "function ", "const ", "class ").map { lower.indexOf(it) }
            .filter { it >= 0 }.minOrNull() ?: 0
        return CodeBlock("jsx", content.substring(start).trim())
    }
    return null
}

internal fun stripCodeBlocks(content: String): String {
    val stripped = content.replace(Regex("(?s)```[A-Za-z0-9+#.-]*[ \\t]*\\n?.*?(?:```|\\z)"), "").trim()
    if (stripped != content.trim()) return stripped
    // Raw unfenced page code: keep only prose before the code starts.
    val raw = rawWebCode(content) ?: return content
    val idx = content.indexOf(raw.code.take(40))
    return if (idx > 0) content.substring(0, idx).trim() else ""
}

/** Build a real, renderable HTML document for the preview card.
 * HTML passes through (fragment wrapped). React/JSX is converted to
 * equivalent HTML (className->class, expressions resolved to their string
 * literals, style objects dropped) so the page actually renders with its
 * layout/text/buttons instead of a text-only approximation. */
internal fun buildPreviewHtml(block: CodeBlock): String {
    val code = block.code.trim()
    val lang = block.language.lowercase()
    val isHtml = lang in setOf("html", "htm", "") && (code.contains("<html", true) || code.contains("<!doctype", true) ||
        Regex("<(div|main|section|header|body|h1|p|button)[\\s>]").containsMatchIn(code))
    val bodyHtml: String = when {
        code.contains("<html", true) || code.contains("<!doctype", true) -> return code
        isHtml -> code
        lang in setOf("jsx", "tsx", "react", "js", "javascript", "ts", "typescript") -> jsxToHtml(code)
        lang == "css" -> "<style>$code</style><div class=\"preview-sample\"><h1>Preview</h1><p>Styled sample text.</p><button>Button</button></div>"
        else -> return ""
    }
    if (bodyHtml.isBlank()) return ""
    return """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
*{box-sizing:border-box}body{margin:0;font-family:system-ui,-apple-system,'Segoe UI',Roboto,sans-serif;color:#14141c;background:#fff;line-height:1.5}
img{max-width:100%}button{cursor:pointer;font:inherit}a{color:#5b4bdb}
input,textarea,select{font:inherit;padding:10px 12px;border:1px solid #d8d8e4;border-radius:10px}
</style></head><body>$bodyHtml</body></html>"""
}

internal fun jsxToHtml(code: String): String {
    var jsx = code
    // Take the returned JSX if present.
    val retIdx = Regex("return\\s*\\(?").find(jsx)?.range?.last
    if (retIdx != null) jsx = jsx.substring(retIdx + 1)
    val firstTag = jsx.indexOf('<')
    if (firstTag < 0) return ""
    jsx = jsx.substring(firstTag)
    // Cut trailing JS after the JSX root closes / export statements.
    jsx = jsx.replace(Regex("(?s)\\n\\s*(export\\s+default|export\\s+const|const\\s+\\w+\\s*=|function\\s+\\w+\\s*\\().*"), "")
    jsx = jsx.trim().removeSuffix(");").removeSuffix(")").trim()
    // Fragments
    jsx = jsx.replace(Regex("</?\\s*>"), "")
    // Attributes: className/htmlFor, drop event handlers and style objects, resolve simple expressions
    jsx = jsx.replace("className=", "class=").replace("htmlFor=", "for=")
    jsx = jsx.replace(Regex("\\son\\w+\\s*=\\s*\\{[^}]*\\}"), "")
    jsx = jsx.replace(Regex("\\sstyle\\s*=\\s*\\{\\{[^}]*\\}\\}"), "")
    jsx = jsx.replace(Regex("\\sstyle\\s*=\\s*\\{[^}]*\\}"), "")
    jsx = jsx.replace(Regex("=\\{\\s*[\"']([^\"']*)[\"']\\s*\\}"), "=\"$1\"")
    jsx = jsx.replace(Regex("=\\{[^}]*\\}"), "")
    // Text expressions: {'text'} / {"text"} keep text; {variable} and {items.map(...)} drop
    jsx = jsx.replace(Regex("\\{\\s*[\"']([^\"']*)[\"']\\s*\\}"), "$1")
    jsx = jsx.replace(Regex("(?s)\\{[^{}]*\\.map\\s*\\(.*"), "")
    jsx = jsx.replace(Regex("\\{[^}]*\\}"), "")
    // Capitalised component tags -> div, keep inner content
    jsx = jsx.replace(Regex("<([A-Z][A-Za-z0-9]*)(\\s[^>]*)?>"), "<div>")
    jsx = jsx.replace(Regex("</[A-Z][A-Za-z0-9]*>"), "</div>")
    // Self-closing non-void tags
    jsx = jsx.replace(Regex("<(div|span|p|button|a|li|section|main|header|footer|h[1-6])(\\s[^>]*)?/>"), "<$1$2></$1>")
    return jsx.trim()
}

/** Native preview lines from React/HTML code: visible text only, no WebView. */
internal fun previewLinesFromCode(code: String): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    val tagRegex = Regex("(?is)<(h1|h2|h3|p|button|a|span|li|title)[^>]*>(.*?)</\\1>")
    tagRegex.findAll(code).forEach { m ->
        val text = m.groupValues[2].replace(Regex("(?s)<[^>]+>"), " ")
            .replace(Regex("\\{[^}]*\\}"), " ").replace(Regex("\\s+"), " ").trim()
        if (text.isNotBlank()) out.add(m.groupValues[1].lowercase() to text)
    }
    if (out.isEmpty()) {
        // Fallback: quoted strings that look like visible copy.
        Regex("[\"']([A-Z][A-Za-z0-9 ,.!?'-]{2,60})[\"']").findAll(code).take(6)
            .forEach { out.add("p" to it.groupValues[1]) }
    }
    return out.distinctBy { it.second }.take(14)
}

@Composable
fun ChatScreen(
    agents: List<AgentEntity>,
    activeAgent: AgentEntity?,
    allModels: List<ModelEntryEntity> = emptyList(),
    messages: List<ChatMessageEntity>,
    isSending: Boolean,
    prefillText: String?,
    onPrefillConsumed: () -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenCall: () -> Unit,
    onSelectAgent: (String) -> Unit,
    onSelectModel: (agentId: String, modelId: String) -> Unit = { _, _ -> },
    onSelectEffort: (agentId: String, effort: String) -> Unit = { _, _ -> },
    onOpenAgentSettings: (String) -> Unit,
    onSendMessage: (text: String, attachmentName: String?, attachmentMime: String?) -> Unit,
    onOpenGithub: () -> Unit = {},
    onStopRun: () -> Unit = {}
) {
    val semantic = MultiAgentThemeTokens.semantic
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val isScrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 4 }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    var inputText by remember { mutableStateOf("") }
    var attachedName by remember { mutableStateOf<String?>(null) }
    var attachedMime by remember { mutableStateOf<String?>(null) }
    var showAgentMenu by remember { mutableStateOf(false) }
    var showModelMenu by remember { mutableStateOf(false) }

    val agentModels = remember(allModels, activeAgent?.id) {
        if (activeAgent == null) emptyList() else allModels.filter { it.agentId == activeAgent.id }
    }
    val pickerModels = remember(activeAgent, agentModels) {
        computeTopPickerModels(activeAgent, agentModels)
    }

    LaunchedEffect(prefillText) {
        if (!prefillText.isNullOrBlank()) {
            inputText = if (inputText.isBlank()) prefillText else "$inputText $prefillText"
            onPrefillConsumed()
        }
    }

    LaunchedEffect(messages.size, isSending) {
        val total = messages.size + (if (isSending) 1 else 0)
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val resolvedName = runCatching {
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (cursor.moveToFirst() && nameIdx >= 0) cursor.getString(nameIdx) else null
                }
            }.getOrNull() ?: uri.lastPathSegment ?: "attachment"
            attachedName = resolvedName
            attachedMime = context.contentResolver.getType(uri)
        }
    }

    val bgColor = MaterialTheme.colorScheme.background

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Message Thread or Clean Not-Configured Empty State + Localized Frosted Top Header
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (messages.isEmpty() && !isSending) {
                    ChatEmptyState(
                        activeAgent = activeAgent,
                        onConfigure = {
                            val id = activeAgent?.id ?: "main-agent"
                            onOpenAgentSettings(id)
                        },
                        onSwitchPrompt = { prompt -> inputText = prompt },
                        modifier = Modifier.padding(top = statusTop + 56.dp)
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 720.dp)
                            .align(Alignment.Center),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = statusTop + 66.dp,
                            bottom = 18.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            MessageBubbleItem(
                                message = msg,
                                onOpenSettings = {
                                    onOpenAgentSettings(msg.agentId ?: activeAgent?.id ?: "main-agent")
                                }
                            )
                        }
                        if (isSending) {
                            item(key = "sending_indicator") {
                                ThinkingDotsBubble(activeAgent = activeAgent)
                            }
                        }
                    }
                }

                TopFloatingBar(
                    showBack = false,
                    showLeftButton = false,
                    onLeftClick = onOpenDrawer,
                    onCallClick = onOpenCall,
                    isScrolled = isScrolled,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .zIndex(2f)
                )
            }

            // Bottom Backdrop (exact web fade: 0 -> .55 -> .92 -> solid to bottom) + Overlapping Composer & Shelf
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.28f to bgColor.copy(alpha = 0.55f),
                                0.50f to bgColor.copy(alpha = 0.92f),
                                0.62f to bgColor,
                                1.0f to bgColor
                            )
                        )
                    )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 448.dp)
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 8.dp)
                        .navigationBarsPadding()
                        .padding(bottom = 2.dp)
                ) {
                    Column {
                    if (isSending) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp),
                            horizontalArrangement = Arrangement.Center) {
                            Surface(onClick = onStopRun, shape = RoundedCornerShape(999.dp),
                                color = semantic.cardContainer, border = BorderStroke(1.dp, semantic.borderSubtle),
                                modifier = Modifier.testTag("chat_stop_pill")) {
                                Text("Working…  ■ Stop", Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    color = semantic.textPrimary, fontSize = 12.sp)
                            }
                        }
                    }
                    ComposerWithOverlaidShelf(
                        agents = agents,
                        activeAgent = activeAgent,
                        pickerModels = pickerModels,
                        contextFraction = contextUsageFraction(messages, inputText, activeAgent?.selectedModel ?: ""),
                        inputText = inputText,
                        onInputChange = { inputText = it },
                        attachedName = attachedName,
                        onClearAttachment = {
                            attachedName = null
                            attachedMime = null
                        },
                        isSending = isSending,
                        showAgentMenu = showAgentMenu,
                        onToggleAgentMenu = { showAgentMenu = it },
                        showModelMenu = showModelMenu,
                        onToggleModelMenu = { showModelMenu = it },
                        onSelectAgent = onSelectAgent,
                        onSelectModel = { modelId ->
                            val agentId = activeAgent?.id
                            if (agentId != null) {
                                onSelectModel(agentId, modelId)
                            }
                        },
                        onSelectEffort = { effort ->
                            val agentId = activeAgent?.id
                            if (agentId != null) onSelectEffort(agentId, effort)
                        },
                        onOpenDrawer = onOpenDrawer,
                        onOpenGithub = onOpenGithub,
                        onAttachClick = { documentPicker.launch(arrayOf("*/*")) },
                        onMicClick = onOpenCall,
                        onSend = {
                            val canSend = (inputText.isNotBlank() || !attachedName.isNullOrBlank()) && !isSending
                            if (canSend) {
                                onSendMessage(inputText, attachedName, attachedMime)
                                inputText = ""
                                attachedName = null
                                attachedMime = null
                            }
                        }
                    )
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerWithOverlaidShelf(
    agents: List<AgentEntity>,
    activeAgent: AgentEntity?,
    pickerModels: List<ModelEntryEntity>,
    contextFraction: Float = 0f,
    inputText: String,
    onInputChange: (String) -> Unit,
    attachedName: String?,
    onClearAttachment: () -> Unit,
    isSending: Boolean,
    showAgentMenu: Boolean,
    onToggleAgentMenu: (Boolean) -> Unit,
    showModelMenu: Boolean,
    onToggleModelMenu: (Boolean) -> Unit,
    onSelectAgent: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectEffort: (String) -> Unit = {},
    onOpenDrawer: () -> Unit,
    onAttachClick: () -> Unit,
    onMicClick: () -> Unit,
    onSend: () -> Unit,
    onOpenGithub: () -> Unit = {}
) {
    val semantic = MultiAgentThemeTokens.semantic
    val overlap = 16.dp // exact web .as-shelf margin-top: -16px
    val composerShape = RoundedCornerShape(16.dp) // exact web .as-ask border-radius: 16px
    val shelfShape = RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp) // exact web .as-shelf 0 0 12px 12px

    Layout(
        content = {
            // Child 0: Bottom Shelf (tucked 16dp under composer card, border-top: 0 -> ZERO double seam)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp) // exact web .as-shelf margin: -16px 8px 0 8px
                    .zIndex(0f)
                    .testTag("chat_bottom_shelf")
                    .clip(shelfShape)
                    .background(semantic.shelfContainer)
                    .drawBehind {
                        // Draw left, bottom, and right border ONLY (no top border / no seam under composer)
                        val strokePx = 1.dp.toPx()
                        val half = strokePx / 2f
                        val r = 12.dp.toPx()
                        val path = Path().apply {
                            moveTo(half, 0f)
                            lineTo(half, size.height - r)
                            quadraticTo(half, size.height - half, r, size.height - half)
                            lineTo(size.width - r, size.height - half)
                            quadraticTo(size.width - half, size.height - half, size.width - half, size.height - r)
                            lineTo(size.width - half, 0f)
                        }
                        drawPath(
                            path = path,
                            color = semantic.shelfBorder,
                            style = Stroke(width = strokePx)
                        )
                    }
            ) {
                // Soft downward shadow cast from composer card bottom edge onto the shelf
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = overlap)
                        .height(8.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = if (semantic.isDark) 0.42f else 0.14f),
                                    Color.Transparent
                                )
                            )
                        )
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = overlap)
                        .height(48.dp)
                        .padding(start = 0.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Left: Robot + Folder icons (exact web #shelfAgent + #shelfProject, icon-only at 354dp)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy((-8).dp)
                    ) {
                        Box {
                            IconButton(
                                onClick = { onToggleAgentMenu(true) },
                                modifier = Modifier.testTag("chat_agent_switcher")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.SmartToy,
                                    contentDescription = stringResource(R.string.cd_switch_agent),
                                    tint = semantic.shelfText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = showAgentMenu,
                                onDismissRequest = { onToggleAgentMenu(false) },
                                offset = DpOffset(0.dp, (-6).dp),
                                containerColor = semantic.menuContainer,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, semantic.menuBorder),
                                modifier = Modifier
                                    .widthIn(min = 212.dp, max = 250.dp)
                                    .testTag("chat_agent_picker_menu")
                            ) {
                                agents.forEach { agent ->
                                    val isSelected = agent.id == activeAgent?.id
                                    DropdownMenuItem(
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                        text = {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(
                                                        if (isSelected && semantic.isDark) Color.White.copy(alpha = 0.06f)
                                                        else Color.Transparent
                                                    )
                                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = agent.name,
                                                    style = MaterialTheme.typography.bodyMedium.copy(
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.SemiBold
                                                    ),
                                                    color = if (isSelected) semantic.textPrimary else semantic.textSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                if (isSelected) {
                                                    Spacer(modifier = Modifier.width(10.dp))
                                                    // Exact web tick badge: 22dp white circle, black bold checkmark inside
                                                    Box(
                                                        contentAlignment = Alignment.Center,
                                                        modifier = Modifier
                                                            .size(22.dp)
                                                            .clip(CircleShape)
                                                            .background(
                                                                if (semantic.isDark) Color.White else semantic.textPrimary
                                                            )
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Check,
                                                            contentDescription = "Selected",
                                                            tint = if (semantic.isDark) Color.Black else Color.White,
                                                            modifier = Modifier.size(13.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                        onClick = {
                                            onToggleAgentMenu(false)
                                            onSelectAgent(agent.id)
                                        }
                                    )
                                }
                            }
                        }

                        IconButton(
                            onClick = onOpenDrawer,
                            modifier = Modifier.testTag("chat_open_threads_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Folder,
                                contentDescription = stringResource(R.string.cd_open_chats),
                                tint = semantic.shelfText,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        // GitHub chip (official Octocat mark + label, web parity) -> VM/GitHub clone
                        Row(
                            modifier = Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                                .clickable { onOpenGithub() }.padding(horizontal = 4.dp)
                                .testTag("chat_github_chip"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GithubOctocatIcon(tint = semantic.shelfText, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("GitHub", color = semantic.shelfText, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }

                    // Right: In-Chat Model Picker (CPU chip + model name / "Add API") — ALWAYS stays in Chat
                    val hasSelectedModel = !activeAgent?.selectedModel.isNullOrBlank()
                    val modelOrAddApiText = activeAgent?.selectedModel?.ifBlank { "Add API" } ?: "Add API"

                    Box {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onToggleModelMenu(true) }
                                .padding(horizontal = 6.dp)
                                .testTag("chat_model_chip"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Memory,
                                contentDescription = null,
                                tint = semantic.shelfText,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = modelOrAddApiText,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = if (hasSelectedModel) JetBrainsMonoFamily else MaterialTheme.typography.bodySmall.fontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = if (hasSelectedModel) semantic.textPrimary else semantic.shelfText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 160.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = showModelMenu,
                            onDismissRequest = { onToggleModelMenu(false) },
                            offset = DpOffset(0.dp, (-6).dp),
                            containerColor = semantic.menuContainer,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, semantic.menuBorder),
                            modifier = Modifier
                                .widthIn(min = 216.dp, max = 256.dp)
                                .heightIn(max = 380.dp)
                                .testTag("chat_model_picker_menu")
                        ) {
                            if (pickerModels.isEmpty()) {
                                DropdownMenuItem(
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    text = {
                                        Column {
                                            Text(
                                                text = "No models saved yet",
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                ),
                                                color = semantic.textPrimary
                                            )
                                            Text(
                                                text = "Load or add models in Agent Settings",
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                                color = semantic.textSecondary
                                            )
                                        }
                                    },
                                    onClick = { onToggleModelMenu(false) }
                                )
                            } else {
                                pickerModels.forEach { modelEntry ->
                                    val isSelected = modelEntry.modelId == activeAgent?.selectedModel
                                    DropdownMenuItem(
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                        text = {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(
                                                        if (isSelected && semantic.isDark) Color.White.copy(alpha = 0.06f)
                                                        else Color.Transparent
                                                    )
                                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = modelEntry.modelId,
                                                        style = MaterialTheme.typography.bodyMedium.copy(
                                                            fontFamily = JetBrainsMonoFamily,
                                                            fontSize = 12.5.sp,
                                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                                        ),
                                                        color = if (isSelected) semantic.textPrimary else semantic.textSecondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    if (modelEntry.testStatus == "WORKING" && modelEntry.latencyMs != null) {
                                                        Text(
                                                            text = AppViewModel.formatLatency(modelEntry.latencyMs),
                                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                            color = semantic.green
                                                        )
                                                    }
                                                }
                                                if (isSelected) {
                                                    Spacer(modifier = Modifier.width(10.dp))
                                                    Box(
                                                        contentAlignment = Alignment.Center,
                                                        modifier = Modifier
                                                            .size(22.dp)
                                                            .clip(CircleShape)
                                                            .background(
                                                                if (semantic.isDark) Color.White else semantic.textPrimary
                                                            )
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Check,
                                                            contentDescription = "Model selected",
                                                            tint = if (semantic.isDark) Color.Black else Color.White,
                                                            modifier = Modifier.size(13.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                        onClick = {
                                            onToggleModelMenu(false)
                                            onSelectModel(modelEntry.modelId)
                                        }
                                    )
                                }
                            }
                            // Thinking effort white slider (Low/Medium/High/Max), synced with Settings
                            HorizontalDivider(color = semantic.borderSubtle, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp).testTag("chat_effort_slider")) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("Thinking effort", style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = semantic.textPrimary)
                                    Text(activeAgent?.thinkingEffort ?: "Low", style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), color = semantic.textSecondary)
                                }
                                val effortLevels = listOf("Low", "Medium", "High", "Max")
                                val effortIndex = effortLevels.indexOfFirst { it.equals(activeAgent?.thinkingEffort, true) }.coerceAtLeast(0)
                                Slider(
                                    value = effortIndex.toFloat(),
                                    onValueChange = { onSelectEffort(effortLevels[it.toInt().coerceIn(0, 3)]) },
                                    valueRange = 0f..3f,
                                    steps = 2,
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = Color.White,
                                        inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                                        activeTickColor = Color.Black.copy(alpha = 0.55f),
                                        inactiveTickColor = Color.White.copy(alpha = 0.7f)
                                    ),
                                    modifier = Modifier.fillMaxWidth().height(32.dp)
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    effortLevels.forEach { lvl ->
                                        Text(lvl, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = if (lvl.equals(activeAgent?.thinkingEffort, true)) semantic.textPrimary else semantic.textSecondary)
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                            }
                        }
                    }
                }
            }

            // Child 1: Big Charcoal Composer Card (exact linear-gradient #29292F -> #242429, 16dp radius, #404048 border)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(1f)
                    .shadow(
                        elevation = if (semantic.isDark) 16.dp else 6.dp,
                        shape = composerShape,
                        ambientColor = Color.Black.copy(alpha = 0.55f),
                        spotColor = Color.Black.copy(alpha = 0.65f)
                    )
                    .clip(composerShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(semantic.composerStart, semantic.composerEnd),
                            start = Offset.Zero,
                            end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
                        )
                    )
                    .drawWithContent {
                        drawContent()
                        // Subtle top inner sheen: inset 0 1px 0 #ffffff07
                        if (semantic.isDark) {
                            drawLine(
                                color = Color.White.copy(alpha = 0.055f),
                                start = Offset(14.dp.toPx(), 1.dp.toPx()),
                                end = Offset(size.width - 14.dp.toPx(), 1.dp.toPx()),
                                strokeWidth = 1.dp.toPx()
                            )
                        }
                        // Exact 1dp outer border (#404048)
                        val strokePx = 1.dp.toPx()
                        drawRoundRect(
                            color = semantic.composerBorder,
                            topLeft = Offset(strokePx / 2f, strokePx / 2f),
                            size = Size(size.width - strokePx, size.height - strokePx),
                            cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                            style = Stroke(width = strokePx)
                        )
                    }
                    .testTag("chat_composer_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 4.dp)
                ) {
                    if (!attachedName.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (semantic.isDark) Color.White.copy(alpha = 0.08f) else semantic.pillContainer,
                            modifier = Modifier.padding(bottom = 8.dp, end = 10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 10.dp, end = 2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AttachFile,
                                    contentDescription = null,
                                    tint = semantic.textSecondary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = attachedName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = semantic.composerText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 200.dp)
                                )
                                IconButton(onClick = onClearAttachment) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Remove attachment",
                                        tint = semantic.textSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    BasicTextField(
                        value = inputText,
                        onValueChange = onInputChange,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = semantic.composerText,
                            fontSize = 14.sp,
                            lineHeight = 22.sp
                        ),
                        cursorBrush = SolidColor(semantic.composerText),
                        maxLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 34.dp)
                            .padding(start = 2.dp, end = 10.dp, top = 2.dp, bottom = 6.dp)
                            .testTag("chat_message_input"),
                        decorationBox = { innerTextField ->
                            Box {
                                if (inputText.isEmpty()) {
                                    Text(
                                        text = "Ask anything",
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontSize = 14.sp,
                                            lineHeight = 22.sp
                                        ),
                                        color = semantic.textTertiary
                                    )
                                }
                                innerTextField()
                            }
                        }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        // Left: Paperclip (exact web #A1A1AA, 18dp, no bg/border)
                        IconButton(
                            onClick = onAttachClick,
                            modifier = Modifier
                                .offset(x = (-10).dp)
                                .size(40.dp)
                                .testTag("chat_attach_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AttachFile,
                                contentDescription = stringResource(R.string.cd_attach_file),
                                tint = semantic.textSecondary,
                                modifier = Modifier
                                    .size(19.dp)
                                    .graphicsLayer { rotationZ = -35f }
                            )
                        }

                        // Right: Mic + Send with context ring (exact web spacing)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = onMicClick,
                                modifier = Modifier.testTag("chat_mic_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Mic,
                                    contentDescription = stringResource(R.string.cd_voice_input),
                                    tint = semantic.textSecondary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(2.dp))
                            val canSend = (inputText.isNotBlank() || !attachedName.isNullOrBlank()) && !isSending
                            DoubleRingSendButton(
                                contextFraction = contextFraction,
                                canSend = canSend,
                                isSending = isSending,
                                onClick = onSend
                            )
                        }
                    }
                }
            }
        }
    ) { measurables, constraints ->
        val overlapPx = overlap.roundToPx()
        val shelfPlaceable = measurables[0].measure(constraints.copy(minHeight = 0))
        val composerPlaceable = measurables[1].measure(constraints.copy(minHeight = 0))

        val totalWidth = maxOf(composerPlaceable.width, shelfPlaceable.width)
        val totalHeight = composerPlaceable.height + shelfPlaceable.height - overlapPx

        layout(totalWidth, totalHeight) {
            val shelfX = (totalWidth - shelfPlaceable.width) / 2
            val shelfY = composerPlaceable.height - overlapPx
            shelfPlaceable.placeRelative(x = shelfX, y = shelfY)
            composerPlaceable.placeRelative(x = 0, y = 0)
        }
    }
}

// (Removed top-right composer orb button per user request)

@Composable
private fun DoubleRingSendButton(
    contextFraction: Float = 0f,
    canSend: Boolean,
    isSending: Boolean,
    onClick: () -> Unit
) {
    val semantic = MultiAgentThemeTokens.semantic
    val coreFill = when {
        canSend -> ComposerSendEnabled
        semantic.isDark -> ComposerSendDisabled
        else -> semantic.pillContainer
    }
    val arrowTint = when {
        canSend -> ComposerSendEnabledText
        semantic.isDark -> ComposerSendDisabledText
        else -> semantic.textSecondary
    }
    val outerRingColor = if (semantic.isDark) Color.White.copy(alpha = 0.16f) else Color(0xFFB4B4C0)
    val innerRingColor = if (semantic.isDark) Color(0xFF565562) else Color(0xFF9393A2)

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = canSend, onClick = onClick)
            .testTag("chat_send_button")
    ) {
        Canvas(modifier = Modifier.size(42.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val outerR = size.minDimension / 2f - 1.dp.toPx()
            val innerR = outerR - 3.dp.toPx()
            val coreR = 17.dp.toPx().coerceAtMost(innerR - 1.dp.toPx())

            // Outer grey context ring (matches web .as-send::before conic ring track rgba(255,255,255,.16))
            drawCircle(
                color = outerRingColor,
                radius = outerR,
                center = c,
                style = Stroke(width = 1.8.dp.toPx())
            )
            // Inner grey ring
            drawCircle(
                color = innerRingColor,
                radius = innerR,
                center = c,
                style = Stroke(width = 1.dp.toPx())
            )
            // Core fill (#42404A disabled / #9B7BE1 enabled — exact web --kc-send tokens)
            drawCircle(
                color = coreFill,
                radius = coreR,
                center = c
            )

            // Working context ring: purple arc grows with real context usage.
            if (contextFraction > 0f) {
                drawArc(
                    color = ComposerContextPurple,
                    startAngle = -90f,
                    sweepAngle = 360f * contextFraction.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = Offset(c.x - outerR, c.y - outerR),
                    size = Size(outerR * 2, outerR * 2),
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        if (isSending) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = arrowTint
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.ArrowUpward,
                contentDescription = stringResource(R.string.cd_send_message),
                tint = arrowTint,
                modifier = Modifier.size(17.dp)
            )
        }
    }
}

@Composable
private fun ChatEmptyState(
    activeAgent: AgentEntity?,
    onConfigure: () -> Unit,
    onSwitchPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = MultiAgentThemeTokens.semantic
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            color = semantic.cardContainer,
            border = BorderStroke(1.dp, semantic.borderSubtle),
            modifier = Modifier.size(56.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                AgentGlyph(
                    iconType = activeAgent?.iconType ?: "cpu",
                    tint = semantic.textPrimary,
                    size = 24.dp
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = activeAgent?.name ?: "Main Agent",
            style = MaterialTheme.typography.headlineSmall,
            color = semantic.textPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (activeAgent?.isConfigured == true) {
                "${activeAgent.role} · ${activeAgent.selectedModel}"
            } else {
                "Configure a Base URL, API key, and model to start sending real requests."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = semantic.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
        Spacer(modifier = Modifier.height(20.dp))
        if (activeAgent?.isConfigured != true) {
            PrimaryPillButton(
                text = "Configure endpoint",
                leadingIcon = Icons.Rounded.Settings,
                onClick = onConfigure,
                testTag = "chat_empty_configure_button"
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedPillButton(
                    text = "Check team",
                    onClick = { onSwitchPrompt("Ask Agent 1 about its capabilities") }
                )
                OutlinedPillButton(
                    text = "Summarize",
                    onClick = { onSwitchPrompt("Summarize what you can help me with") }
                )
            }
        }
    }
}

@Composable
private fun MessageBubbleItem(
    message: ChatMessageEntity,
    onOpenSettings: () -> Unit
) {
    val semantic = MultiAgentThemeTokens.semantic

    when (message.senderType) {
        "USER" -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp), // exact web .msg-user .bubble radius: 16px
                    color = semantic.userBubbleContainer,
                    modifier = Modifier.widthIn(max = 290.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        if (!message.attachmentName.isNullOrBlank()) {
                            Text(
                                text = "📎 ${message.attachmentName}",
                                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                color = semantic.userBubbleContent.copy(alpha = 0.72f),
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }
                        Text(
                            text = message.content,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 14.sp,
                                lineHeight = 20.sp
                            ),
                            color = semantic.userBubbleContent
                        )
                    }
                }
            }
        }

        "ERROR" -> {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "${message.agentLabel.ifBlank { "Agent" }}  •  ${message.modelId}",
                    style = MaterialTheme.typography.labelMedium,
                    color = semantic.red,
                    modifier = Modifier.padding(start = 2.dp, bottom = 4.dp)
                )
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = semantic.cardContainer,
                    border = BorderStroke(1.dp, semantic.borderSubtle),
                    modifier = Modifier.fillMaxWidth(0.92f)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = semantic.red,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = message.content,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp
                                ),
                                color = semantic.red
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedPillButton(
                            text = "Open settings",
                            onClick = onOpenSettings,
                            contentColor = semantic.textPrimary,
                            borderColor = semantic.borderStrong
                        )
                    }
                }
            }
        }

        else -> {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 2.dp, bottom = 4.dp)
                ) {
                    Text(
                        text = message.agentLabel.ifBlank { "Leader" },
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = MaterialTheme.typography.bodyMedium.fontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.2.sp
                        ),
                        color = if (semantic.isDark) Color.White else semantic.textPrimary
                    )
                    Text(
                        text = "  •  ",
                        style = MaterialTheme.typography.labelMedium,
                        color = semantic.textSecondary
                    )
                    Text(
                        text = message.modelId,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp
                        ),
                        color = semantic.textSecondary
                    )
                }
                Surface(
                    shape = RoundedCornerShape(16.dp), // exact web .msg .text radius: 16px
                    color = semantic.cardContainer,
                    border = BorderStroke(1.dp, semantic.borderSubtle),
                    modifier = Modifier.fillMaxWidth(0.92f)
                ) {
                    Column(modifier = Modifier.padding(top = 6.dp, bottom = 16.dp)) {
                        if (!message.delegationSummary.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = semantic.inputContainer,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
                            ) {
                                Text(
                                    text = message.delegationSummary,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                    color = semantic.greenBright,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        if (!message.diagramJson.isNullOrBlank() && message.diagramJson.contains("\"kind\"")) {
                            UniversalOutputWindow(outputJson = message.diagramJson, modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 10.dp))
                        } else if (!message.diagramJson.isNullOrBlank()) {
                            PipelineDiagramWindow(
                                diagramJson = message.diagramJson,
                                modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 10.dp)
                            )
                        }
                        val legacyDiagram = remember(message.content, message.diagramJson) {
                            if (message.diagramJson.isNullOrBlank() && MermaidDiagram.containsMermaid(message.content)) {
                                MermaidDiagram.parseReply(message.content)
                            } else null
                        }
                        if (legacyDiagram != null) {
                            DiagramWindow(
                                title = "",
                                nodes = legacyDiagram.nodes,
                                edges = legacyDiagram.edges,
                                modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 10.dp)
                            )
                        }
                        val codeBlocks = remember(message.content) { extractCodeBlocks(message.content) }
                        codeBlocks.forEach { block ->
                            CodePreviewCard(block = block, modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 10.dp))
                        }
                        val proseText = legacyDiagram?.cleanedText?.ifBlank { message.content }
                            ?: if (codeBlocks.isNotEmpty()) stripCodeBlocks(message.content) else message.content
                        if (proseText.isNotBlank()) {
                            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                                FormattedMarkdownText(
                                    markdown = proseText,
                                    textColor = semantic.textPrimary,
                                    mutedColor = semantic.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class DiagramNodeVisual(
    val id: String,
    val title: String,
    val owner: String,
    val layer: Int,
    val status: String,
    val isCritical: Boolean
)

private data class DiagramEdgeVisual(
    val from: String,
    val to: String
)

/**
 * Strictly diagram-only window inside chat message for showing pipeline DAG work.
 * Contains zero pills, zero buttons, and zero editing controls.
 */

/** Code card with Preview/Code icon toggle. Preview is native (no WebView):
 * visible React/HTML text rendered as a simple page. */
@Composable
private fun CodePreviewCard(block: CodeBlock, title: String = "", modifier: Modifier = Modifier) {
    val semantic = MultiAgentThemeTokens.semantic
    var showPreview by remember(block.code) { mutableStateOf(true) }
    var fullScreen by remember(block.code) { mutableStateOf(false) }
    val previewLines = remember(block.code) { previewLinesFromCode(block.code) }
    Surface(
        shape = RoundedCornerShape(14.dp), color = semantic.inputContainer,
        border = BorderStroke(1.dp, semantic.borderSubtle),
        modifier = modifier.fillMaxWidth().testTag("chat_code_preview_card")
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title.ifBlank { block.language.ifBlank { "code" } },
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = semantic.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                // Icon toggle: eye = preview, </> = code
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(999.dp))
                        .background(if (semantic.isDark) Color.White.copy(alpha = 0.08f) else semantic.pillContainer)
                        .padding(2.dp)
                ) {
                    IconButton(onClick = { fullScreen = true }, modifier = Modifier.size(34.dp).testTag("code_preview_fullscreen")) {
                        Icon(Icons.Outlined.OpenInFull, contentDescription = "Full screen preview",
                            tint = semantic.textSecondary, modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = { showPreview = true }, modifier = Modifier.size(34.dp).testTag("code_preview_toggle")) {
                        Icon(Icons.Outlined.Visibility, contentDescription = "Preview",
                            tint = if (showPreview) semantic.textPrimary else semantic.textSecondary, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { showPreview = false }, modifier = Modifier.size(34.dp).testTag("code_code_toggle")) {
                        Icon(Icons.Outlined.Code, contentDescription = "Code",
                            tint = if (!showPreview) semantic.textPrimary else semantic.textSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }
            HorizontalDivider(color = semantic.borderSubtle)
            val previewHtml = remember(block.code, block.language) { buildPreviewHtml(block) }
            if (showPreview && previewHtml.isNotBlank()) {
                // Real rendered web page preview inside the card. This is a
                // preview surface for agent-generated page code only; the app
                // UI itself is fully native Compose.
                WebPreviewSurface(previewHtml, Modifier.fillMaxWidth().height(380.dp).testTag("code_preview_web"))
            } else if (showPreview) {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp)
                        .verticalScroll(rememberScrollState())
                        .background(if (semantic.isDark) Color(0xFF111114) else Color.White)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (previewLines.isEmpty()) {
                        Text("Preview: no visible text in this code yet. Tap </> to see code.",
                            color = semantic.textSecondary, fontSize = 13.sp)
                    }
                    previewLines.forEach { (tag, text) ->
                        when (tag) {
                            "h1" -> Text(text, color = semantic.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp)
                            "h2" -> Text(text, color = semantic.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold, lineHeight = 25.sp)
                            "h3", "title" -> Text(text, color = semantic.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            "button", "a" -> Surface(shape = RoundedCornerShape(999.dp), color = semantic.textPrimary) {
                                Text(text, color = if (semantic.isDark) Color.Black else Color.White,
                                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                            }
                            "li" -> Text("•  $text", color = semantic.textPrimary, fontSize = 14.sp, lineHeight = 20.sp)
                            else -> Text(text, color = semantic.textSecondary, fontSize = 14.sp, lineHeight = 20.sp)
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(block.code, color = semantic.textPrimary,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, lineHeight = 17.sp))
                }
            }
        }
    }
    if (fullScreen) {
        val previewHtml = remember(block.code, block.language) { buildPreviewHtml(block) }
        Dialog(onDismissRequest = { fullScreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(modifier = Modifier.fillMaxSize(), color = Color.White) {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(title.ifBlank { block.language.ifBlank { "Preview" } },
                            color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        IconButton(onClick = { fullScreen = false }, modifier = Modifier.size(40.dp).testTag("code_preview_fullscreen_close")) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close full screen", tint = Color.Black, modifier = Modifier.size(20.dp))
                        }
                    }
                    if (previewHtml.isNotBlank()) {
                        WebPreviewSurface(previewHtml, Modifier.fillMaxWidth().weight(1f).testTag("code_preview_web_full"))
                    } else {
                        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                            Text(block.code, color = Color.Black, fontSize = 12.sp, fontFamily = JetBrainsMonoFamily)
                        }
                    }
                }
            }
        }
    }
}

/** Agent-generated page preview surface. Drag/scroll/zoom work inside the
 * card: touch is not stolen by the chat list, pinch zoom is enabled, and
 * the page loads once (recomposition must not reset scroll position). */
@Composable
private fun WebPreviewSurface(previewHtml: String, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                webViewClient = WebViewClient()
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                isVerticalScrollBarEnabled = true
                isHorizontalScrollBarEnabled = true
                isNestedScrollingEnabled = true
                setBackgroundColor(android.graphics.Color.WHITE)
                setOnTouchListener { v, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
            }
        },
        update = { wv ->
            if (wv.tag != previewHtml) {
                wv.tag = previewHtml
                wv.loadDataWithBaseURL(null, previewHtml, "text/html", "utf-8", null)
            }
        },
        onRelease = { wv -> wv.stopLoading(); wv.destroy() },
        modifier = modifier
    )
}

@Composable
private fun UniversalOutputWindow(outputJson: String, modifier: Modifier = Modifier) {
    val semantic = MultiAgentThemeTokens.semantic
    val parsed = remember(outputJson) {
        runCatching { org.json.JSONObject(outputJson) }.getOrNull()
    } ?: return
    val kind = parsed.optString("kind", "diagram")
    val title = parsed.optString("title")
    val content = parsed.optString("content")
    val url = parsed.optString("url")
    if (kind == "diagram") {
        val nodesArr = parsed.optJSONArray("nodes")
        if (nodesArr != null && nodesArr.length() > 0) {
            val edgesArr = parsed.optJSONArray("edges") ?: org.json.JSONArray()
            val nodes = remember(outputJson) {
                buildList {
                    for (i in 0 until nodesArr.length()) {
                        val o = nodesArr.optJSONObject(i) ?: continue
                        add(
                            MermaidDiagram.Node(
                                id = o.optString("id"),
                                title = o.optString("title").ifBlank { o.optString("id") },
                                detail = o.optString("detail"),
                                shape = o.optString("shape", "box"),
                                layer = o.optInt("layer", 0)
                            )
                        )
                    }
                }
            }
            val edges = remember(outputJson) {
                buildList {
                    for (i in 0 until edgesArr.length()) {
                        val e = edgesArr.optJSONObject(i) ?: continue
                        add(MermaidDiagram.Edge(e.optString("from"), e.optString("to"), e.optString("label")))
                    }
                }
            }
            DiagramWindow(title = title, nodes = nodes, edges = edges, modifier = modifier)
            return
        }
        // Diagram content that arrived as mermaid/flowchart text: parse and draw it.
        val fromText = remember(content) { MermaidDiagram.diagramJsonFromToolContent(content, title) }
        if (fromText != null) {
            UniversalOutputWindow(outputJson = fromText, modifier = modifier)
            return
        }
    }
    if (kind == "code" || kind == "html" || kind == "react" || kind == "jsx") {
        val lang = parsed.optString("language").ifBlank { if (kind == "html") "html" else "jsx" }
        CodePreviewCard(block = CodeBlock(lang, content), title = title, modifier = modifier)
        return
    }
    Surface(shape = RoundedCornerShape(14.dp), color = semantic.inputContainer,
        border = BorderStroke(1.dp, semantic.borderSubtle), modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleSmall, color = semantic.textPrimary)
            when (kind) {
                "image", "video" -> Text(url.ifBlank { content }, color = semantic.textPrimary,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily, fontSize = 12.sp))
                else -> Text(content, color = semantic.textPrimary,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = if (kind == "table") JetBrainsMonoFamily else MaterialTheme.typography.bodyMedium.fontFamily,
                        fontSize = 13.sp, lineHeight = 19.sp))
            }
        }
    }
}

/**
 * In-chat diagram window (bug 18). Clean architecture-map look: warm dotted
 * canvas #F6F2E9, panel #FFFCF6, ink, accent #B9481F, coloured node fills.
 * The window is only a viewpoint: the diagram is laid out at full scale,
 * however big, and the user pans / pinch-zooms (10%-1000%) to view it.
 * Nothing is fitted, cramped or cut. Diagram only - the only controls are
 * small icon-only view controls (font, labels, lens, return).
 */
@Composable
private fun DiagramWindow(
    title: String,
    nodes: List<MermaidDiagram.Node>,
    edges: List<MermaidDiagram.Edge>,
    modifier: Modifier = Modifier
) {
    val isDark = MultiAgentThemeTokens.semantic.isDark
    val canvasBg = if (isDark) Color(0xFF161410) else Color(0xFFF6F2E9)
    val dotColor = if (isDark) Color(0xFF2E2A21) else Color(0xFFDDD6C7)
    val panel = if (isDark) Color(0xFF211D17) else Color(0xFFFFFCF6)
    val border = if (isDark) Color(0xFF3D372C) else Color(0xFFD9D1C3)
    val ink = if (isDark) Color(0xFFF7F1E3) else Color(0xFF141312)
    val muted = if (isDark) Color(0xFFC9BFA9) else Color(0xFF5C574F)
    val accent = if (isDark) Color(0xFFFF8A50) else Color(0xFFB9481F)

    val nodeW = 176.dp
    val layerGap = 158.dp
    val colGap = 204.dp
    val layers = remember(nodes) { nodes.groupBy { it.layer }.entries.sortedBy { it.key }.map { it.value } }
    val maxCols = layers.maxOfOrNull { it.size } ?: 1
    val contentW = colGap * maxCols + 32.dp
    val contentH = layerGap * layers.size + 32.dp
    fun nodeHeight(n: MermaidDiagram.Node) = if (n.detail.isBlank()) 62.dp else 88.dp
    val positions = remember(nodes) {
        buildMap {
            layers.forEachIndexed { li, layerNodes ->
                val rowW = colGap * layerNodes.size
                val startX = (contentW - rowW) / 2 + 14.dp
                layerNodes.forEachIndexed { ni, n ->
                    put(n.id, (startX + colGap * ni) to (16.dp + layerGap * li))
                }
            }
        }
    }

    var scale by remember(nodes) { mutableStateOf(1f) }
    var offset by remember(nodes) { mutableStateOf(Offset.Zero) }
    var showLabels by remember { mutableStateOf(true) }
    var bigFont by remember { mutableStateOf(false) }
    var windowSize by remember { mutableStateOf(Size.Zero) }
    val baseDensityValue = androidx.compose.ui.platform.LocalDensity.current.density

    Surface(
        shape = RoundedCornerShape(14.dp), color = canvasBg,
        border = BorderStroke(1.dp, border),
        modifier = modifier.fillMaxWidth().testTag("chat_diagram_window")
    ) {
        Column {
            // Slim visual header: title + icon-only view controls (mobile).
            Row(
                modifier = Modifier.fillMaxWidth().background(panel)
                    .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(accent),
                    contentAlignment = Alignment.Center
                ) {
                    Text("◆", color = panel, fontSize = 11.sp)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title.ifBlank { "Diagram" },
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = SpaceGroteskFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.sp
                    ),
                    color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { bigFont = !bigFont }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.TextFields, contentDescription = "Font size",
                        tint = if (bigFont) accent else muted, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { showLabels = !showLabels }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Label, contentDescription = "Wire labels",
                        tint = if (showLabels) accent else muted, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = {
                        // Lens: view the whole diagram (viewpoint only, layout unchanged).
                        if (windowSize.width > 0 && contentW.value > 0) {
                            val fit = minOf(
                                windowSize.width / (contentW.value * baseDensityValue),
                                windowSize.height / (contentH.value * baseDensityValue)
                            ).coerceIn(0.1f, 10f)
                            scale = fit; offset = Offset.Zero
                        }
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Outlined.Search, contentDescription = "View whole diagram",
                        tint = muted, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = { scale = 1f; offset = Offset.Zero },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Outlined.RestartAlt, contentDescription = "Return to start view",
                        tint = muted, modifier = Modifier.size(18.dp))
                }
            }
            Box(
                modifier = Modifier.fillMaxWidth().height(420.dp).clip(RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp))
                    .onSizeChanged { windowSize = Size(it.width.toFloat(), it.height.toFloat()) }
                    .pointerInput(nodes) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(0.1f, 10f)
                            offset += pan
                        }
                    }
            ) {
                // Vector-sharp zoom: content is re-laid-out/redrawn at the zoom
                // density instead of bitmap-scaling a layer, so letters, boxes
                // and circles stay crisp at any zoom (10%-1000%).
                val baseDensity = androidx.compose.ui.platform.LocalDensity.current
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides
                        androidx.compose.ui.unit.Density(baseDensity.density * scale, baseDensity.fontScale)
                ) {
                Box(
                    modifier = Modifier.size(contentW, contentH)
                        .graphicsLayer {
                            translationX = offset.x; translationY = offset.y
                            transformOrigin = TransformOrigin(0f, 0f)
                        }
                        .drawBehind {
                            val step = 22.dp.toPx()
                            var x = step / 2
                            while (x < size.width) {
                                var y = step / 2
                                while (y < size.height) {
                                    drawCircle(dotColor, radius = 1.4.dp.toPx(), center = Offset(x, y))
                                    y += step
                                }
                                x += step
                            }
                        }
                ) {
                    // Orthogonal labelled wires.
                    Canvas(modifier = Modifier.size(contentW, contentH)) {
                        val wire = if (isDark) Color(0xFFA79B84) else Color(0xFF8A8172)
                        edges.forEach { e ->
                            val from = positions[e.from] ?: return@forEach
                            val to = positions[e.to] ?: return@forEach
                            val fromNode = nodes.firstOrNull { it.id == e.from }
                            val x1 = (from.first + nodeW / 2).toPx()
                            val y1 = (from.second + (fromNode?.let { nodeHeight(it) } ?: 62.dp)).toPx()
                            val x2 = (to.first + nodeW / 2).toPx()
                            val y2 = to.second.toPx()
                            val midY = (y1 + y2) / 2
                            val path = Path().apply {
                                moveTo(x1, y1); lineTo(x1, midY); lineTo(x2, midY); lineTo(x2, y2)
                            }
                            drawPath(path, wire, style = Stroke(width = 1.6.dp.toPx()))
                            // Arrowhead at target.
                            val ah = 7.dp.toPx()
                            val dir = if (y2 >= y1) 1f else -1f
                            drawPath(
                                Path().apply {
                                    moveTo(x2, y2)
                                    lineTo(x2 - ah * 0.6f, y2 - ah * dir)
                                    lineTo(x2 + ah * 0.6f, y2 - ah * dir)
                                    close()
                                },
                                accent
                            )
                            drawCircle(accent, radius = 2.4.dp.toPx(), center = Offset(x1, y1))
                        }
                    }
                    // Wire labels.
                    if (showLabels) {
                        edges.filter { it.label.isNotBlank() }.forEach { e ->
                            val from = positions[e.from] ?: return@forEach
                            val to = positions[e.to] ?: return@forEach
                            val midX = (from.first + to.first) / 2 + nodeW / 2
                            val midY = (from.second + to.second) / 2 + 36.dp
                            Surface(
                                shape = RoundedCornerShape(6.dp), color = panel,
                                border = BorderStroke(1.dp, border),
                                modifier = Modifier.offset(x = midX - 34.dp, y = midY)
                                    .widthIn(max = 110.dp)
                            ) {
                                Text(
                                    e.label, color = muted, fontSize = 10.sp,
                                    fontFamily = JetBrainsMonoFamily, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    // Node cards.
                    nodes.forEach { n ->
                        val pos = positions[n.id] ?: return@forEach
                        val (fill, stroke) = if (isDark) when (n.shape) {
                            "diamond" -> Color(0xFF4A3A10) to Color(0xFFFFC94D)
                            "circle" -> Color(0xFF33255E) to Color(0xFFB197FC)
                            "round" -> Color(0xFF173D24) to Color(0xFF69DB7C)
                            else -> when (kotlin.math.abs(n.id.hashCode()) % 3) {
                                0 -> Color(0xFF4D2A12) to Color(0xFFFFA94D)
                                1 -> panel to Color(0xFF6B6152)
                                else -> Color(0xFF12314D) to Color(0xFF74C0FC)
                            }
                        } else when (n.shape) {
                            "diamond" -> Color(0xFFFFEC99) to Color(0xFFF08C00)
                            "circle" -> Color(0xFFE5DBFF) to Color(0xFF6741D9)
                            "round" -> Color(0xFFD3F9D8) to Color(0xFF2B8A3E)
                            else -> when (kotlin.math.abs(n.id.hashCode()) % 3) {
                                0 -> Color(0xFFFFD8A8) to Color(0xFFD9480F)
                                1 -> panel to Color(0xFFC4B9A6)
                                else -> Color(0xFFE7F5FF) to Color(0xFF1971C2)
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(if (n.shape == "diamond") 6.dp else 12.dp),
                            color = fill, border = BorderStroke(1.4.dp, stroke),
                            shadowElevation = 2.dp,
                            modifier = Modifier.offset(x = pos.first, y = pos.second)
                                .width(nodeW).height(nodeHeight(n))
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (n.shape == "diamond") {
                                        Text("◆ ", color = accent, fontSize = 11.sp)
                                    }
                                    Text(
                                        n.title, color = ink,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = SpaceGroteskFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = if (bigFont) 15.sp else 13.sp,
                                            lineHeight = if (bigFont) 19.sp else 17.sp
                                        ),
                                        maxLines = 2, overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (n.detail.isNotBlank()) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        n.detail, color = muted,
                                        fontSize = if (bigFont) 12.5.sp else 11.sp,
                                        lineHeight = if (bigFont) 16.sp else 14.sp,
                                        maxLines = 3, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun PipelineDiagramWindow(
    diagramJson: String,
    modifier: Modifier = Modifier
) {
    val semantic = MultiAgentThemeTokens.semantic
    val parsed = remember(diagramJson) {
        runCatching {
            val root = org.json.JSONObject(diagramJson)
            val nodesArr = root.optJSONArray("nodes") ?: org.json.JSONArray()
            val edgesArr = root.optJSONArray("edges") ?: org.json.JSONArray()
            val nodes = buildList {
                for (i in 0 until nodesArr.length()) {
                    val o = nodesArr.optJSONObject(i) ?: continue
                    add(
                        DiagramNodeVisual(
                            id = o.optString("id"),
                            title = o.optString("title").ifBlank { o.optString("id") },
                            owner = o.optString("owner"),
                            layer = o.optInt("layer", 0),
                            status = o.optString("status", "DONE"),
                            isCritical = o.optBoolean("isCritical", false)
                        )
                    )
                }
            }
            val edges = buildList {
                for (i in 0 until edgesArr.length()) {
                    val e = edgesArr.optJSONObject(i) ?: continue
                    add(DiagramEdgeVisual(from = e.optString("from"), to = e.optString("to")))
                }
            }
            nodes to edges
        }.getOrElse { emptyList<DiagramNodeVisual>() to emptyList() }
    }

    val nodes = parsed.first
    val edges = parsed.second
    if (nodes.isEmpty()) return

    val layers = remember(nodes) {
        nodes.groupBy { it.layer }.entries.sortedBy { it.key }.map { it.value }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = semantic.inputContainer,
        border = BorderStroke(1.dp, semantic.borderSubtle),
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_pipeline_diagram_window")
    ) {
        Box(modifier = Modifier.padding(10.dp)) {
            val edgeColor = semantic.borderStrong
            val criticalEdgeColor = semantic.amber.copy(alpha = 0.75f)
            val nodePositions = remember(diagramJson) { mutableMapOf<String, Pair<Int, Int>>() }
            remember(layers) {
                nodePositions.clear()
                layers.forEachIndexed { li, layerNodes ->
                    layerNodes.forEachIndexed { ni, n ->
                        nodePositions[n.id] = li to ni
                    }
                }
                true
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                layers.forEachIndexed { layerIdx, layerNodes ->
                    if (layerIdx > 0 && edges.isNotEmpty()) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                        ) {
                            val prevCount = layers[layerIdx - 1].size.coerceAtLeast(1)
                            val currCount = layerNodes.size.coerceAtLeast(1)
                            edges.forEach { edge ->
                                val fromPos = nodePositions[edge.from] ?: return@forEach
                                val toPos = nodePositions[edge.to] ?: return@forEach
                                if (toPos.first == layerIdx && fromPos.first == layerIdx - 1) {
                                    val x1 = size.width * ((fromPos.second + 0.5f) / prevCount.toFloat())
                                    val x2 = size.width * ((toPos.second + 0.5f) / currCount.toFloat())
                                    val isCrit = layerNodes[toPos.second].isCritical &&
                                        layers[layerIdx - 1][fromPos.second].isCritical
                                    drawLine(
                                        color = if (isCrit) criticalEdgeColor else edgeColor,
                                        start = Offset(x1, 0f),
                                        end = Offset(x2, size.height),
                                        strokeWidth = if (isCrit) 1.8.dp.toPx() else 1.dp.toPx()
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        layerNodes.forEach { node ->
                            val dotColor = when (node.status) {
                                "DONE" -> semantic.green
                                "CACHED" -> Color(0xFF60A5FA)
                                "PROVIDER_ERROR", "QUALITY_FAILED" -> semantic.red
                                else -> semantic.amber
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = semantic.cardContainer,
                                border = BorderStroke(
                                    1.dp,
                                    if (node.isCritical) semantic.amber.copy(alpha = 0.45f) else semantic.borderSubtle
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Canvas(modifier = Modifier.size(6.dp)) {
                                            drawCircle(color = dotColor)
                                        }
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = node.title,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium
                                            ),
                                            color = semantic.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (node.owner.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = node.owner,
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
                                            color = semantic.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThinkingDotsBubble(activeAgent: AgentEntity?) {
    val semantic = MultiAgentThemeTokens.semantic
    val infiniteTransition = rememberInfiniteTransition(label = "thinkingDots")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "thinkingPhase"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chat_thinking_indicator")
    ) {
        Text(
            text = "${activeAgent?.name ?: "Leader"}  •  ${activeAgent?.selectedModel.orEmpty()}",
            style = MaterialTheme.typography.labelMedium,
            color = semantic.textSecondary,
            modifier = Modifier.padding(start = 2.dp, bottom = 4.dp)
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = semantic.cardContainer,
            border = BorderStroke(1.dp, semantic.borderSubtle)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (index in 0..2) {
                    val shifted = (phase + index * 0.22f) % 1f
                    val wave = ((sin(shifted * 2f * PI.toFloat()) + 1f) * 0.5f)
                    val dotAlpha = 0.28f + 0.72f * wave
                    val dotScale = 0.80f + 0.35f * wave
                    Box(
                        modifier = Modifier
                            .size((7f * dotScale).dp)
                            .alpha(dotAlpha)
                            .clip(CircleShape)
                            .background(semantic.textPrimary)
                    )
                }
            }
        }
    }
}

/** Official GitHub Octocat mark (16x16 path), drawn as vector — no WebView. */
@Composable
fun GithubOctocatIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val p = androidx.compose.ui.graphics.Path().apply {
            // Simplified octocat silhouette scaled to canvas
            val w = size.width; val h = size.height
            moveTo(w*0.50f, h*0.02f)
            cubicTo(w*0.78f, h*0.02f, w*0.98f, h*0.22f, w*0.98f, h*0.46f)
            cubicTo(w*0.98f, h*0.66f, w*0.86f, h*0.80f, w*0.70f, h*0.88f)
            lineTo(w*0.70f, h*0.98f); lineTo(w*0.58f, h*0.98f); lineTo(w*0.58f, h*0.86f)
            cubicTo(w*0.52f, h*0.88f, w*0.48f, h*0.88f, w*0.42f, h*0.86f)
            lineTo(w*0.42f, h*0.98f); lineTo(w*0.30f, h*0.98f); lineTo(w*0.30f, h*0.88f)
            cubicTo(w*0.14f, h*0.80f, w*0.02f, h*0.66f, w*0.02f, h*0.46f)
            cubicTo(w*0.02f, h*0.22f, w*0.22f, h*0.02f, w*0.50f, h*0.02f)
            close()
        }
        drawPath(p, tint)
    }
}
