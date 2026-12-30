package com.example.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MultiAgentThemeTokens

@Composable
fun CircularActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "",
    containerColor: Color = MultiAgentThemeTokens.semantic.frostedContainer,
    contentColor: Color = MultiAgentThemeTokens.semantic.textPrimary,
    borderColor: Color = MultiAgentThemeTokens.semantic.borderSubtle,
    badgeText: String? = null
) {
    Box(modifier = modifier) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick)
                .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
        ) {
            Surface(
                shape = CircleShape,
                color = containerColor,
                border = BorderStroke(1.dp, borderColor),
                shadowElevation = if (MultiAgentThemeTokens.semantic.isDark) 10.dp else 4.dp,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = contentDescription,
                        tint = contentColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        if (!badgeText.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MultiAgentThemeTokens.semantic.userBubbleContainer)
                    .border(1.dp, MaterialTheme.colorScheme.background, RoundedCornerShape(10.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MultiAgentThemeTokens.semantic.userBubbleContent
                )
            }
        }
    }
}

@Composable
fun FrostedCallPillButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "top_call_button"
) {
    val semantic = MultiAgentThemeTokens.semantic
    val frostedBorder = semantic.borderSubtle
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = 58.dp, height = 48.dp)
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = semantic.frostedContainer,
            border = BorderStroke(1.dp, frostedBorder),
            shadowElevation = if (semantic.isDark) 10.dp else 4.dp,
            modifier = Modifier.size(width = 58.dp, height = 44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.Call,
                    contentDescription = contentDescription,
                    tint = if (semantic.isDark) Color.White else semantic.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun TopFloatingBar(
    showBack: Boolean,
    onLeftClick: () -> Unit,
    onCallClick: () -> Unit,
    modifier: Modifier = Modifier,
    showLeftButton: Boolean = true,
    isScrolled: Boolean = false
) {
    val semantic = MultiAgentThemeTokens.semantic
    val frostedBorder = semantic.borderSubtle
    val bgColor = MaterialTheme.colorScheme.background
    val frostAlpha by animateFloatAsState(
        targetValue = if (isScrolled) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "headerFrostAlpha"
    )

    Box(modifier = modifier.fillMaxWidth()) {
        if (frostAlpha > 0.01f) {
            // Thin localized frosted header backdrop behind status bar + top controls, feathered softly at bottom
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to bgColor.copy(alpha = 0.78f * frostAlpha),
                                0.70f to bgColor.copy(alpha = 0.62f * frostAlpha),
                                0.88f to bgColor.copy(alpha = 0.24f * frostAlpha),
                                1.0f to Color.Transparent
                            )
                        )
                    )
                    .testTag("top_header_frost")
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .padding(bottom = 10.dp)
                        .blur(radius = 12.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    semantic.frostedContainer.copy(alpha = 0.42f * frostAlpha),
                                    Color.Transparent
                                )
                            )
                        )
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showLeftButton) {
                CircularActionButton(
                    icon = if (showBack) Icons.AutoMirrored.Rounded.ArrowBack else Icons.Rounded.Menu,
                    contentDescription = stringResource(
                        if (showBack) R.string.cd_navigate_back else R.string.cd_open_menu
                    ),
                    onClick = onLeftClick,
                    containerColor = semantic.frostedContainer,
                    contentColor = if (semantic.isDark) Color.White else semantic.textPrimary,
                    borderColor = frostedBorder,
                    testTag = if (showBack) "top_back_button" else "top_menu_button"
                )
            } else {
                Spacer(modifier = Modifier.size(48.dp))
            }
            FrostedCallPillButton(
                contentDescription = stringResource(R.string.cd_voice_call),
                onClick = onCallClick,
                testTag = "top_call_button"
            )
        }
    }
}

@Composable
fun ProviderGlyphIcon(
    providerName: String,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier
) {
    val semantic = MultiAgentThemeTokens.semantic
    val key = providerName.trim().lowercase()
    val glyphColor = if (semantic.isDark) Color.White else semantic.textPrimary
    val bgCutout = semantic.menuContainer

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f
        val strokeW = (w * 0.095f).coerceAtLeast(1.5.dp.toPx())

        when {
            key == "meta" -> {
                // Crisp white continuous infinity figure-8 loop
                val path = Path().apply {
                    moveTo(cx, cy)
                    cubicTo(w * 0.30f, h * 0.14f, w * 0.06f, h * 0.36f, w * 0.14f, h * 0.64f)
                    cubicTo(w * 0.22f, h * 0.84f, w * 0.41f, h * 0.72f, cx, cy)
                    cubicTo(w * 0.59f, h * 0.28f, w * 0.78f, h * 0.16f, w * 0.86f, h * 0.36f)
                    cubicTo(w * 0.94f, h * 0.64f, w * 0.70f, h * 0.86f, cx, cy)
                }
                drawPath(
                    path = path,
                    color = glyphColor,
                    style = Stroke(width = strokeW * 1.15f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
            key.contains("gemini") || key == "google" -> {
                // Solid 4-pointed Gemini star
                val path = Path().apply {
                    moveTo(cx, h * 0.07f)
                    quadraticTo(cx, cy, w * 0.93f, cy)
                    quadraticTo(cx, cy, cx, h * 0.93f)
                    quadraticTo(cx, cy, w * 0.07f, cy)
                    quadraticTo(cx, cy, cx, h * 0.07f)
                    close()
                }
                drawPath(path = path, color = glyphColor)
            }
            key == "openai" -> {
                // OpenAI 6-petal interwoven knot
                val petal = Path().apply {
                    moveTo(cx - w * 0.07f, cy - h * 0.10f)
                    lineTo(cx - w * 0.07f, h * 0.16f)
                    cubicTo(cx - w * 0.07f, h * 0.06f, cx + w * 0.18f, h * 0.06f, cx + w * 0.21f, h * 0.24f)
                    lineTo(cx + w * 0.09f, cy - h * 0.02f)
                }
                for (i in 0 until 6) {
                    rotate(degrees = i * 60f, pivot = Offset(cx, cy)) {
                        drawPath(
                            path = petal,
                            color = glyphColor,
                            style = Stroke(width = strokeW * 0.82f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                }
            }
            key.contains("anthropic") || key.contains("claude") -> {
                // Claude 12-ray starburst asterisk
                val rays = 12
                for (i in 0 until rays) {
                    val angle = Math.toRadians(i * (360.0 / rays) - 90.0)
                    val outerR = if (i % 2 == 0) w * 0.44f else w * 0.36f
                    val innerR = w * 0.09f
                    val x1 = cx + (innerR * kotlin.math.cos(angle)).toFloat()
                    val y1 = cy + (innerR * kotlin.math.sin(angle)).toFloat()
                    val x2 = cx + (outerR * kotlin.math.cos(angle)).toFloat()
                    val y2 = cy + (outerR * kotlin.math.sin(angle)).toFloat()
                    drawLine(
                        color = glyphColor,
                        start = Offset(x1, y1),
                        end = Offset(x2, y2),
                        strokeWidth = strokeW * 0.9f,
                        cap = StrokeCap.Round
                    )
                }
            }
            key == "openrouter" -> {
                // Branching fork with two arrowheads pointing top-right and bottom-right
                val topBranch = Path().apply {
                    moveTo(w * 0.14f, cy)
                    lineTo(w * 0.34f, cy)
                    quadraticTo(w * 0.48f, cy, w * 0.78f, h * 0.26f)
                }
                val bottomBranch = Path().apply {
                    moveTo(w * 0.14f, cy)
                    lineTo(w * 0.34f, cy)
                    quadraticTo(w * 0.48f, cy, w * 0.78f, h * 0.74f)
                }
                val arrowTop = Path().apply {
                    moveTo(w * 0.65f, h * 0.18f)
                    lineTo(w * 0.83f, h * 0.24f)
                    lineTo(w * 0.70f, h * 0.39f)
                }
                val arrowBottom = Path().apply {
                    moveTo(w * 0.70f, h * 0.61f)
                    lineTo(w * 0.83f, h * 0.76f)
                    lineTo(w * 0.65f, h * 0.82f)
                }
                drawPath(topBranch, glyphColor, style = Stroke(strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(bottomBranch, glyphColor, style = Stroke(strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(arrowTop, glyphColor, style = Stroke(strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(arrowBottom, glyphColor, style = Stroke(strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            key == "groq" -> {
                // Groq rounded lowercase 'g' / 9 loop
                drawCircle(
                    color = glyphColor,
                    radius = w * 0.21f,
                    center = Offset(w * 0.48f, h * 0.41f),
                    style = Stroke(width = strokeW * 1.05f)
                )
                val stem = Path().apply {
                    moveTo(w * 0.69f, h * 0.41f)
                    lineTo(w * 0.69f, h * 0.68f)
                    cubicTo(w * 0.69f, h * 0.86f, w * 0.42f, h * 0.88f, w * 0.32f, h * 0.78f)
                }
                drawPath(
                    path = stem,
                    color = glyphColor,
                    style = Stroke(width = strokeW * 1.05f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
            key == "deepseek" -> {
                // DeepSeek left-facing whale silhouette with raised tail fluke and spout fin
                val whale = Path().apply {
                    moveTo(w * 0.14f, h * 0.56f)
                    cubicTo(w * 0.14f, h * 0.28f, w * 0.46f, h * 0.22f, w * 0.62f, h * 0.42f)
                    // top fin
                    lineTo(w * 0.67f, h * 0.30f)
                    lineTo(w * 0.72f, h * 0.44f)
                    // tail stem & upper fluke
                    cubicTo(w * 0.77f, h * 0.42f, w * 0.82f, h * 0.28f, w * 0.87f, h * 0.24f)
                    cubicTo(w * 0.89f, h * 0.32f, w * 0.86f, h * 0.42f, w * 0.80f, h * 0.48f)
                    // lower fluke
                    cubicTo(w * 0.87f, h * 0.50f, w * 0.90f, h * 0.58f, w * 0.84f, h * 0.63f)
                    cubicTo(w * 0.78f, h * 0.62f, w * 0.74f, h * 0.57f, w * 0.70f, h * 0.62f)
                    // belly back to nose
                    cubicTo(w * 0.56f, h * 0.82f, w * 0.18f, h * 0.80f, w * 0.14f, h * 0.56f)
                    close()
                }
                drawPath(path = whale, color = glyphColor)
                // Eye/smile cutout
                drawCircle(color = bgCutout, radius = w * 0.055f, center = Offset(w * 0.33f, h * 0.52f))
            }
            key == "grok" || key == "xai" -> {
                drawCircle(glyphColor, radius = w * 0.40f, center = Offset(cx, cy), style = Stroke(width = strokeW * 0.95f))
                drawLine(glyphColor, Offset(w * 0.24f, h * 0.76f), Offset(w * 0.78f, h * 0.22f), strokeWidth = strokeW * 1.2f, cap = StrokeCap.Round)
            }
            else -> {
                drawCircle(semantic.textSecondary, radius = w * 0.34f, center = Offset(cx, cy), style = Stroke(width = strokeW))
                drawCircle(semantic.textSecondary, radius = w * 0.11f, center = Offset(cx, cy))
            }
        }
    }
}

@Composable
fun StatusDot(
    color: Color,
    size: Dp = 8.dp,
    pulsing: Boolean = false,
    modifier: Modifier = Modifier
) {
    val alpha = if (pulsing) {
        val transition = rememberInfiniteTransition(label = "dotPulse")
        val value by transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.35f,
            animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
            label = "dotAlpha"
        )
        value
    } else 1f

    Box(
        modifier = modifier
            .size(size)
            .alpha(alpha)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun AgentGlyph(
    iconType: String,
    tint: Color = MultiAgentThemeTokens.semantic.textPrimary,
    size: Dp = 20.dp
) {
    val vector = when (iconType.lowercase()) {
        "sparkle" -> Icons.Outlined.AutoAwesome
        "split" -> Icons.AutoMirrored.Outlined.CallSplit
        else -> Icons.Outlined.Memory
    }
    Icon(
        imageVector = vector,
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(size)
    )
}

@Composable
fun TickCircleBadge(
    passed: Boolean?,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val semantic = MultiAgentThemeTokens.semantic
    val borderColor = when (passed) {
        true -> semantic.green
        false -> semantic.red
        null -> semantic.borderStrong
    }
    val tint = when (passed) {
        true -> semantic.green
        false -> semantic.red
        null -> semantic.textTertiary
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(18.dp)
            .clip(CircleShape)
            .border(1.8.dp, borderColor, CircleShape)
    ) {
        if (passed == true) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(11.dp)
            )
        } else if (passed == false) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(11.dp)
            )
        }
    }
}

@Composable
fun DarkSurfaceCard(
    modifier: Modifier = Modifier,
    borderColor: Color = MultiAgentThemeTokens.semantic.borderSubtle,
    containerColor: Color = MultiAgentThemeTokens.semantic.cardContainer,
    cornerRadius: Dp = 16.dp,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

@Composable
fun PrimaryPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: ImageVector? = null,
    testTag: String = "",
    compact: Boolean = false
) {
    val semantic = MultiAgentThemeTokens.semantic
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = RoundedCornerShape(999.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = semantic.userBubbleContainer,
            contentColor = semantic.userBubbleContent,
            disabledContainerColor = semantic.pillContainer,
            disabledContentColor = semantic.textTertiary
        ),
        contentPadding = if (compact) PaddingValues(horizontal = 14.dp, vertical = 6.dp) else PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        modifier = modifier
            .heightIn(min = if (compact) 38.dp else 48.dp)
            .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = semantic.userBubbleContent
            )
            Spacer(modifier = Modifier.width(8.dp))
        } else if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(text = text, style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun OutlinedPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    testTag: String = "",
    compact: Boolean = false,
    containerColor: Color = MultiAgentThemeTokens.semantic.inputContainer,
    contentColor: Color = MultiAgentThemeTokens.semantic.textPrimary,
    borderColor: Color = MultiAgentThemeTokens.semantic.borderStrong
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, borderColor),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        contentPadding = if (compact) PaddingValues(horizontal = 13.dp, vertical = 6.dp) else PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        modifier = modifier
            .heightIn(min = if (compact) 38.dp else 48.dp)
            .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(text = text, style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
fun DarkTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String? = null,
    placeholder: String = "",
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6,
    monospace: Boolean = false,
    isSecret: Boolean = false,
    cornerRadius: Dp = 16.dp,
    containerColor: Color = MultiAgentThemeTokens.semantic.cardContainer,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    testTag: String = ""
) {
    val semantic = MultiAgentThemeTokens.semantic
    var secretVisible by remember { mutableStateOf(false) }

    Column(modifier = modifier) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.3.sp
                ),
                color = semantic.textSecondary,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            placeholder = {
                Text(
                    text = placeholder,
                    style = TextStyle(
                        fontFamily = if (monospace) JetBrainsMonoFamily else FontFamily.Default,
                        fontSize = 14.sp
                    ),
                    color = semantic.textTertiary
                )
            },
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = if (monospace) JetBrainsMonoFamily else MaterialTheme.typography.bodyMedium.fontFamily,
                color = semantic.textPrimary
            ),
            visualTransformation = if (isSecret && !secretVisible) {
                PasswordVisualTransformation()
            } else VisualTransformation.None,
            trailingIcon = if (isSecret) {
                {
                    IconButton(onClick = { secretVisible = !secretVisible }) {
                        Icon(
                            imageVector = if (secretVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = stringResource(R.string.cd_toggle_secret_visibility),
                            tint = semantic.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else null,
            keyboardOptions = keyboardOptions,
            shape = RoundedCornerShape(cornerRadius),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = containerColor,
                unfocusedContainerColor = containerColor,
                focusedBorderColor = semantic.amber,
                unfocusedBorderColor = semantic.borderSubtle,
                cursorColor = semantic.textPrimary,
                focusedTextColor = semantic.textPrimary,
                unfocusedTextColor = semantic.textPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
        )
    }
}

@Composable
fun DarkDropdownField(
    label: String?,
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    monospace: Boolean = false,
    cornerRadius: Dp = 16.dp,
    containerColor: Color = MultiAgentThemeTokens.semantic.cardContainer,
    optionLeadingIcon: (@Composable (String) -> Unit)? = null,
    matchTriggerWidth: Boolean = false,
    showSelectionCheck: Boolean = true,
    maxMenuHeight: Dp = 320.dp,
    textMaxLines: Int = 1,
    itemVerticalPadding: Dp = 8.dp,
    testTag: String = ""
) {
    val semantic = MultiAgentThemeTokens.semantic
    val density = LocalDensity.current
    var expanded by remember { mutableStateOf(false) }
    var triggerWidthPx by remember { mutableIntStateOf(0) }
    val triggerWidthDp = with(density) { triggerWidthPx.toDp() }

    Column(modifier = modifier) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.3.sp
                ),
                color = semantic.textSecondary,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { triggerWidthPx = it.width }
        ) {
            Surface(
                shape = RoundedCornerShape(cornerRadius),
                color = containerColor,
                border = BorderStroke(
                    1.dp,
                    if (expanded && showSelectionCheck) semantic.amber else semantic.borderSubtle
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable { expanded = true }
                    .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (optionLeadingIcon != null && selected.isNotBlank()) {
                            optionLeadingIcon(selected)
                        }
                        Text(
                            text = selected.ifBlank { "Select" },
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = if (monospace) JetBrainsMonoFamily else MaterialTheme.typography.bodyMedium.fontFamily
                            ),
                            color = if (selected.isBlank()) semantic.textTertiary else semantic.textPrimary,
                            maxLines = 1
                        )
                    }
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = semantic.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            val menuWidthModifier = if (matchTriggerWidth && triggerWidthPx > 0) {
                Modifier
                    .width(triggerWidthDp)
                    .heightIn(max = maxMenuHeight)
            } else {
                Modifier.heightIn(max = maxMenuHeight)
            }

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                offset = if (matchTriggerWidth) DpOffset(0.dp, 6.dp) else DpOffset(0.dp, 2.dp),
                containerColor = semantic.menuContainer,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, semantic.menuBorder),
                modifier = menuWidthModifier
            ) {
                options.forEach { option ->
                    val isSelected = option == selected
                    DropdownMenuItem(
                        contentPadding = if (showSelectionCheck) {
                            PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                        } else {
                            PaddingValues(horizontal = 8.dp, vertical = 1.dp)
                        },
                        text = {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(
                                        if (isSelected && semantic.isDark) Color.White.copy(alpha = 0.06f)
                                        else Color.Transparent
                                    )
                                    .padding(
                                        horizontal = if (showSelectionCheck) 10.dp else 10.dp,
                                        vertical = itemVerticalPadding
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (optionLeadingIcon != null) {
                                        optionLeadingIcon(option)
                                    }
                                    Text(
                                        text = option,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontSize = if (showSelectionCheck) 14.sp else 14.5.sp,
                                            lineHeight = 18.sp,
                                            fontFamily = if (monospace) JetBrainsMonoFamily else MaterialTheme.typography.bodyMedium.fontFamily,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                        ),
                                        color = semantic.textPrimary,
                                        maxLines = textMaxLines
                                    )
                                }
                                if (showSelectionCheck && isSelected) {
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(if (semantic.isDark) Color.White else semantic.textPrimary)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Selected",
                                            tint = if (semantic.isDark) Color.Black else Color.White,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                        },
                        onClick = {
                            expanded = false
                            onSelect(option)
                        }
                    )
                }
            }
        }
    }
}

/** Safe Compose AnnotatedString renderer supporting bold, inline code, and blockquote lines (no HTML/WebView). */
@Composable
fun FormattedMarkdownText(
    markdown: String,
    textColor: Color = MultiAgentThemeTokens.semantic.textPrimary,
    mutedColor: Color = MultiAgentThemeTokens.semantic.textSecondary,
    modifier: Modifier = Modifier
) {
    val lines = remember(markdown) { markdown.lines() }
    val quoteBorderColor = MultiAgentThemeTokens.semantic.borderStrong
    val codeBg = MultiAgentThemeTokens.semantic.pillContainer

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        lines.forEach { rawLine ->
            val isQuote = rawLine.trimStart().startsWith(">")
            val content = if (isQuote) rawLine.trimStart().removePrefix(">").trimStart() else rawLine
            if (content.isBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
            } else {
                val styled = remember(content, textColor, codeBg) {
                    parseInlineStyles(content, codeBg)
                }
                if (isQuote) {
                    Text(
                        text = styled,
                        style = MaterialTheme.typography.bodyLarge,
                        color = mutedColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawBehind {
                                drawLine(
                                    color = quoteBorderColor,
                                    start = Offset(2.dp.toPx(), 2.dp.toPx()),
                                    end = Offset(2.dp.toPx(), size.height - 2.dp.toPx()),
                                    strokeWidth = 2.dp.toPx()
                                )
                            }
                            .padding(start = 12.dp)
                    )
                } else {
                    Text(
                        text = styled,
                        style = MaterialTheme.typography.bodyLarge,
                        color = textColor
                    )
                }
            }
        }
    }
}

private fun parseInlineStyles(text: String, codeBg: Color) = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end != -1) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append(text[i])
                    i++
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end != -1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 13.sp,
                            background = codeBg
                        )
                    ) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(text[i])
                    i++
                }
            }
            else -> {
                append(text[i])
                i++
            }
        }
    }
}
