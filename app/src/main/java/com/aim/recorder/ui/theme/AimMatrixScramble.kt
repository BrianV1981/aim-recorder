package com.aim.recorder.ui.theme

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
 * Canonical A.I.M. Matrix Character Scramble engine ported verbatim from aim-grammar/scramble.ts.
 */
object AimMatrixScramble {
    const val SCRAMBLE_CHARS = "01ABCDEF/>_#$%&*+=?AIM"
    const val TICK_MS = 22L
    const val STEP = 0.62f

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
 * Renders text with the signature A.I.M. Matrix Character Scramble reveal on mount,
 * whenever [triggerKey] changes (e.g. theme switch), and on tap.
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
    overflow: TextOverflow = TextOverflow.Clip,
    scrambleOnTap: Boolean = true
) {
    var replayNonce by remember { mutableIntStateOf(0) }
    var rendered by remember(text) { mutableStateOf(text) }

    LaunchedEffect(text, triggerKey, replayNonce) {
        if (text.isEmpty()) {
            rendered = ""
            return@LaunchedEffect
        }
        var step = 0f
        while (true) {
            val done = floor(step).toInt()
            if (done >= text.length) {
                rendered = text
                break
            }
            rendered = AimMatrixScramble.computeFrame(text, done)
            delay(AimMatrixScramble.TICK_MS)
            step += AimMatrixScramble.STEP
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
        overflow = overflow,
        modifier = tapModifier
    )
}
