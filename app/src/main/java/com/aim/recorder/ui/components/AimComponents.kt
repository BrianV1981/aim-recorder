package com.aim.recorder.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aim.recorder.ui.theme.AimMatrixScramble
import com.aim.recorder.ui.theme.AimScrambleText
import com.aim.recorder.ui.theme.AimUiTheme
import com.aim.recorder.ui.theme.InterFontFamily
import com.aim.recorder.ui.theme.JetBrainsMonoFamily
import com.aim.recorder.ui.theme.LocalAimTokens
import com.aim.recorder.ui.theme.LocalMatrixScramblePulse

/**
 * Hairline-bordered Spotlight card inspired by aim-connect V4 Emerald Matrix.
 */
@Composable
fun AimGlassCard(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    accentBorder: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val tokens = LocalAimTokens.current
    val bgColor = if (highlighted) tokens.cardActive else tokens.card
    val borderColor = accentBorder ?: if (highlighted) tokens.accent.copy(alpha = 0.45f) else tokens.borderHairline

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            content = content
        )
    }
}

/**
 * Pulsing LED status dot matching aim-connect status indicators.
 */
@Composable
fun AimStatusDot(
    color: Color,
    pulsing: Boolean = false,
    sizeDp: Int = 8
) {
    val alpha = if (pulsing) {
        val transition = rememberInfiniteTransition(label = "ledPulse")
        val animated by transition.animateFloat(
            initialValue = 0.4f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "ledAlpha"
        )
        animated
    } else {
        1.0f
    }

    Box(contentAlignment = Alignment.Center) {
        if (pulsing) {
            Box(
                modifier = Modifier
                    .size((sizeDp + 6).dp)
                    .alpha(alpha * 0.35f)
                    .clip(CircleShape)
                    .background(color)
            )
        }
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .alpha(alpha)
                .clip(CircleShape)
                .background(color)
        )
    }
}

@Composable
fun AimMonospacePill(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    leadingDot: Boolean = false,
    pulsing: Boolean = false
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(accentColor.copy(alpha = 0.14f))
            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (leadingDot) {
            AimStatusDot(color = accentColor, pulsing = pulsing, sizeDp = 7)
        }
        Text(
            text = text,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            color = accentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun AimSectionLabel(
    text: String,
    modifier: Modifier = Modifier
) {
    val tokens = LocalAimTokens.current
    Text(
        text = text.uppercase(),
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 1.1.sp,
        color = tokens.accent,
        modifier = modifier
    )
}

/**
 * Primary filled button that activates the Matrix letter scramble effect on every press.
 */
@Composable
fun AimMatrixButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    iconSize: Dp = 18.dp,
    containerColor: Color = LocalAimTokens.current.accent,
    contentColor: Color = LocalAimTokens.current.accentFg,
    shape: Shape = RoundedCornerShape(12.dp),
    fontFamily: FontFamily = InterFontFamily,
    fontWeight: FontWeight = FontWeight.Bold,
    fontSize: TextUnit = 13.sp,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    colors: ButtonColors? = null
) {
    val pulseGlobal = LocalMatrixScramblePulse.current
    var pressNonce by remember { mutableIntStateOf(0) }

    Button(
        onClick = {
            pressNonce++
            pulseGlobal()
            onClick()
        },
        enabled = enabled,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
        colors = colors ?: ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        shape = shape
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(iconSize))
            Spacer(modifier = Modifier.width(6.dp))
        }
        AimScrambleText(
            text = text,
            triggerKey = pressNonce,
            color = contentColor,
            fontFamily = fontFamily,
            fontWeight = fontWeight,
            fontSize = fontSize,
            letterSpacing = letterSpacing,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            scrambleOnTap = false,
            scrambleOnMount = false,
            stepIncrement = AimMatrixScramble.BUTTON_STEP
        )
    }
}

/**
 * Outlined button that activates the Matrix letter scramble effect on every press.
 */
@Composable
fun AimMatrixOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    iconSize: Dp = 16.dp,
    textColor: Color = LocalAimTokens.current.textPrimary,
    border: BorderStroke? = null,
    shape: Shape = RoundedCornerShape(10.dp),
    fontFamily: FontFamily = InterFontFamily,
    fontWeight: FontWeight = FontWeight.Medium,
    fontSize: TextUnit = 12.sp
) {
    val pulseGlobal = LocalMatrixScramblePulse.current
    var pressNonce by remember { mutableIntStateOf(0) }

    OutlinedButton(
        onClick = {
            pressNonce++
            pulseGlobal()
            onClick()
        },
        enabled = enabled,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        border = border,
        shape = shape
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(iconSize))
            Spacer(modifier = Modifier.width(4.dp))
        }
        AimScrambleText(
            text = text,
            triggerKey = pressNonce,
            color = textColor,
            fontFamily = fontFamily,
            fontWeight = fontWeight,
            fontSize = fontSize,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            scrambleOnTap = false,
            scrambleOnMount = false,
            stepIncrement = AimMatrixScramble.BUTTON_STEP
        )
    }
}

/**
 * Selectable chip / pill button that activates the Matrix letter scramble effect on every press.
 */
@Composable
fun AimMatrixChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(8.dp),
    accentColor: Color = LocalAimTokens.current.accent,
    accentFg: Color = LocalAimTokens.current.accentFg
) {
    val tokens = LocalAimTokens.current
    val pulseGlobal = LocalMatrixScramblePulse.current
    var pressNonce by remember { mutableIntStateOf(0) }

    AimScrambleText(
        text = label,
        triggerKey = pressNonce,
        color = if (selected) accentFg else tokens.textSecondary,
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        scrambleOnTap = false,
        scrambleOnMount = false,
        stepIncrement = AimMatrixScramble.BUTTON_STEP,
        modifier = modifier
            .clip(shape)
            .background(if (selected) accentColor else tokens.input)
            .border(1.dp, if (selected) accentColor else tokens.borderHairline, shape)
            .clickable {
                pressNonce++
                pulseGlobal()
                onClick()
            }
            .padding(horizontal = 11.dp, vertical = 6.dp)
    )
}

/**
 * Compact contextual info icon that opens a plain-English explanation dialog.
 */
@Composable
fun AimInfoBubble(
    title: String,
    body: String,
    modifier: Modifier = Modifier
) {
    val tokens = LocalAimTokens.current
    val pulseGlobal = LocalMatrixScramblePulse.current
    var showDialog by remember { mutableStateOf(false) }

    IconButton(
        onClick = {
            pulseGlobal()
            showDialog = true
        },
        modifier = modifier.size(28.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = "Info: $title",
            tint = tokens.accentSecondary,
            modifier = Modifier.size(16.dp)
        )
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            containerColor = tokens.card,
            titleContentColor = tokens.textPrimary,
            textContentColor = tokens.textSecondary,
            title = {
                Text(
                    text = title,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                Text(
                    text = body,
                    fontFamily = InterFontFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                AimMatrixButton(
                    text = "Got it",
                    onClick = { showDialog = false },
                    shape = RoundedCornerShape(10.dp)
                )
            }
        )
    }
}

/**
 * Live audio waveform bar meter driven by normalized RMS levels (0f..1f).
 */
@Composable
fun LiveWaveformCanvas(
    levels: List<Float>,
    modifier: Modifier = Modifier,
    height: Dp = 56.dp,
    activeColor: Color = LocalAimTokens.current.accent,
    inactiveColor: Color = LocalAimTokens.current.borderStrong
) {
    val tokens = LocalAimTokens.current
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(12.dp))
            .background(tokens.consoleBg)
            .border(1.dp, tokens.borderHairline, RoundedCornerShape(12.dp))
    ) {
        val barCount = levels.size.coerceAtLeast(1)
        val horizontalPadding = 12.dp.toPx()
        val usableWidth = (size.width - horizontalPadding * 2f).coerceAtLeast(1f)
        val slotWidth = usableWidth / barCount
        val barWidth = (slotWidth * 0.58f).coerceAtLeast(2f)
        val centerY = size.height / 2f
        val maxHalfHeight = (size.height * 0.40f).coerceAtLeast(4f)

        levels.forEachIndexed { index, rawLevel ->
            val clamped = rawLevel.coerceIn(0.04f, 1.0f)
            val halfH = maxHalfHeight * clamped
            val left = horizontalPadding + index * slotWidth + (slotWidth - barWidth) / 2f
            val barColor = if (rawLevel > 0.08f) activeColor else inactiveColor
            drawRoundRect(
                color = barColor,
                topLeft = Offset(left, centerY - halfH),
                size = Size(barWidth, halfH * 2f),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

/**
 * 2-column visual theme swatch grid covering all 6 canonical A.I.M. themes.
 */
@Composable
fun AimThemeSwatchGrid(
    selectedTheme: AimUiTheme,
    onSelect: (AimUiTheme) -> Unit,
    modifier: Modifier = Modifier
) {
    val themes = AimUiTheme.entries
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (rowIdx in themes.indices step 2) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ThemeSwatchCard(
                    theme = themes[rowIdx],
                    selected = themes[rowIdx] == selectedTheme,
                    onClick = { onSelect(themes[rowIdx]) },
                    modifier = Modifier.weight(1f)
                )
                if (rowIdx + 1 < themes.size) {
                    ThemeSwatchCard(
                        theme = themes[rowIdx + 1],
                        selected = themes[rowIdx + 1] == selectedTheme,
                        onClick = { onSelect(themes[rowIdx + 1]) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeSwatchCard(
    theme: AimUiTheme,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalAimTokens.current
    val pulseGlobal = LocalMatrixScramblePulse.current
    var pressNonce by remember { mutableIntStateOf(0) }
    val borderColor = if (selected) tokens.accent else tokens.borderHairline
    val cardBg = if (selected) tokens.cardActive else tokens.input

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(cardBg)
            .border(if (selected) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable {
                pressNonce++
                pulseGlobal()
                onClick()
            }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(theme.swatchBg)
                    .border(1.dp, tokens.borderStrong, CircleShape)
            )
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(theme.swatchAccent)
            )
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(theme.swatchSecondary)
            )
            Spacer(modifier = Modifier.weight(1f))
            if (selected) {
                AimScrambleText(
                    text = "ACTIVE",
                    triggerKey = pressNonce,
                    color = tokens.accent,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp,
                    scrambleOnTap = false,
                    scrambleOnMount = false,
                    stepIncrement = AimMatrixScramble.BUTTON_STEP
                )
            }
        }
        Column {
            AimScrambleText(
                text = theme.label,
                triggerKey = pressNonce,
                color = tokens.textPrimary,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                scrambleOnTap = false,
                scrambleOnMount = false,
                stepIncrement = AimMatrixScramble.BUTTON_STEP
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = theme.subtitle,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                color = tokens.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Signature A.I.M. Sovereign Hero Banner ("Own your stack. Don't rent a seat.") with Matrix scramble.
 */
@Composable
fun AimSovereignHeroCard(
    badgeText: String,
    subtitle: String,
    triggerKey: Any? = Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalAimTokens.current
    AimGlassCard(
        modifier = modifier,
        highlighted = true,
        accentBorder = tokens.accent.copy(alpha = 0.35f)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AimMonospacePill(
                text = badgeText,
                accentColor = tokens.accent,
                leadingDot = true,
                pulsing = true
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Own your stack.",
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 22.sp,
                    letterSpacing = (-0.5).sp,
                    color = tokens.textPrimary,
                    textAlign = TextAlign.Center
                )
                AimScrambleText(
                    text = "Don't rent a seat.",
                    triggerKey = triggerKey,
                    brush = Brush.horizontalGradient(listOf(tokens.accent, tokens.accentSecondary)),
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 22.sp,
                    letterSpacing = (-0.5).sp,
                    textAlign = TextAlign.Center
                )
            }
            Text(
                text = subtitle,
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = tokens.textSecondary,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * Signature A.I.M. Open-Source & Buy Me a Coffee Support Card (ported from aim-grammar).
 */
@Composable
fun AimCoffeeSupportCard(
    appTitleAndVersion: String,
    description: String,
    onOpenCoffee: () -> Unit,
    onOpenGithub: () -> Unit,
    onOpenEcosystem: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalAimTokens.current
    AimGlassCard(
        modifier = modifier,
        accentBorder = tokens.accent.copy(alpha = 0.32f)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = appTitleAndVersion,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                letterSpacing = 0.6.sp,
                color = tokens.accent,
                textAlign = TextAlign.Center
            )
            Text(
                text = description,
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = tokens.textSecondary,
                textAlign = TextAlign.Center
            )
            AimMatrixButton(
                text = "BUY ME A COFFEE",
                onClick = onOpenCoffee,
                icon = Icons.Default.LocalCafe,
                iconSize = 16.dp,
                containerColor = Color(0xFFFBBF24),
                contentColor = Color(0xFF09090B),
                shape = RoundedCornerShape(10.dp),
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 12.sp,
                letterSpacing = 0.5.sp,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AimMatrixOutlinedButton(
                    text = "[ GITHUB ]",
                    onClick = onOpenGithub,
                    textColor = tokens.textSecondary,
                    border = BorderStroke(1.dp, tokens.borderStrong),
                    shape = RoundedCornerShape(9.dp),
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
                AimMatrixOutlinedButton(
                    text = "[ ECOSYSTEM ]",
                    onClick = onOpenEcosystem,
                    textColor = tokens.textSecondary,
                    border = BorderStroke(1.dp, tokens.borderStrong),
                    shape = RoundedCornerShape(9.dp),
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
