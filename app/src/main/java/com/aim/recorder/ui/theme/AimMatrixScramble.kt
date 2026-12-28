package com.aim.recorder.ui.theme

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import kotlinx.coroutines.delay
import kotlin.math.floor

/**
 * Global Matrix scramble pulse callback & tick counter provided by the app shell.
 * Pressing any button/tab/chip fires [LocalMatrixScramblePulse] so both the pressed control
 * and the top brand header activate the Matrix letter effect together.
 */
val LocalMatrixScramblePulse = staticCompositionLocalOf<() -> Unit> { {} }
val LocalMatrixScrambleTick = compositionLocalOf { 0 }

/**
 * Canonical A.I.M. Matrix Character Scramble engine ported verbatim from aim-grammar/scramble.ts.
 */
object AimMatrixScramble {
    const val SCRAMBLE_CHARS = "01ABCDEF/>_#$%&*+=?AIM"
    const val TICK_MS = 22L
    const val STEP = 0.62f
    const val BUTTON_STEP = 1.05f

    fun computeFrame(text: String, doneChars: Int): String {
        if (text.isEmpty()) return ""
        val locked = doneChars.coerceAtLeast(0)
        if (locked >= text.length) return text
        val sb = StringBuilder(text.length)
        for (idx in text.indices) {
            val ch = text[idx]
            if (ch == ' ' || ch == '\n' || ch == '\t' || idx < locked) {
                sb.append(ch)
            } else {
                val charIdx = (idx * 11 + locked * 5) % SCRAMBLE_CHARS.length
                sb.append(SCRAMBLE_CHARS[charIdx])
            }
        }
        return sb.toString()
    }
}

/**
 * Renders text with the signature A.I.M. Matrix Character Scramble reveal on mount (optional),
 * whenever [triggerKey] changes (e.g. button press or theme switch), and optionally on tap.
 */
@Composable
fun AimScrambleText(
    text: String,
    modifier: Modifier = Modifier,
    triggerKey: Any? = Unit,
    color: Color = Color.Unspecified,
    brush: Brush? = null,
    fontFamily: FontFamily = JetBrainsMonoFamily,
    fontWeight: FontWeight = FontWeight.Bold,
    fontSize: TextUnit = TextUnit.Unspecified,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    softWrap: Boolean = true,
    overflow: TextOverflow = TextOverflow.Clip,
    scrambleOnTap: Boolean = true,
    scrambleOnMount: Boolean = true,
    stepIncrement: Float = AimMatrixScramble.STEP
) {
    var replayNonce by remember { mutableIntStateOf(0) }
    var rendered by remember(text) { mutableStateOf(text) }
    var hasMounted by remember { mutableStateOf(false) }

    LaunchedEffect(text, triggerKey, replayNonce) {
        if (text.isEmpty()) {
            rendered = ""
            hasMounted = true
            return@LaunchedEffect
        }
        if (!hasMounted && !scrambleOnMount) {
            hasMounted = true
            rendered = text
            return@LaunchedEffect
        }
        hasMounted = true
        var step = 0f
        val effectiveStep = stepIncrement.coerceAtLeast(0.1f)
        while (true) {
            val done = floor(step).toInt()
            if (done >= text.length) {
                rendered = text
                break
            }
            rendered = AimMatrixScramble.computeFrame(text, done)
            delay(AimMatrixScramble.TICK_MS)
            step += effectiveStep
        }
    }

    val tapModifier = if (scrambleOnTap) {
        modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null
        ) { replayNonce++ }
    } else {
        modifier
    }

    val style = if (brush != null) {
        TextStyle(
            brush = brush,
            fontFamily = fontFamily,
            fontWeight = fontWeight,
            fontSize = fontSize,
            letterSpacing = letterSpacing,
            lineHeight = lineHeight
        )
    } else {
        TextStyle(
            color = color,
            fontFamily = fontFamily,
            fontWeight = fontWeight,
            fontSize = fontSize,
            letterSpacing = letterSpacing,
            lineHeight = lineHeight
        )
    }

    Text(
        text = rendered,
        style = style,
        textAlign = textAlign,
        maxLines = maxLines,
        softWrap = softWrap,
        overflow = overflow,
        modifier = tapModifier
    )
}
