@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.aim.recorder.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.aim.recorder.R

/**
 * Exact 6 canonical semantic themes unified across aim-grammar, aim-connect V4,
 * aim-mobile-backup, and aim-recorder.
 */
enum class AimUiTheme(
    val key: String,
    val label: String,
    val subtitle: String,
    val swatchBg: Color,
    val swatchAccent: Color,
    val swatchSecondary: Color
) {
    EMERALD(
        key = "emerald",
        label = "Emerald Matrix",
        subtitle = "Onyx · Neon Mint",
        swatchBg = Color(0xFF050505),
        swatchAccent = Color(0xFF00FFA3),
        swatchSecondary = Color(0xFF00B8FF)
    ),
    OLED(
        key = "oled",
        label = "Pure OLED Black",
        subtitle = "True Black · Mint",
        swatchBg = Color(0xFF000000),
        swatchAccent = Color(0xFF00FFA3),
        swatchSecondary = Color(0xFF00B8FF)
    ),
    LIGHT(
        key = "light",
        label = "Daylight Crisp",
        subtitle = "Bright · Forest",
        swatchBg = Color(0xFFF8FAFC),
        swatchAccent = Color(0xFF047857),
        swatchSecondary = Color(0xFF0369A1)
    ),
    NAVY(
        key = "navy",
        label = "Classic AIM Navy",
        subtitle = "Deep Navy · Ember",
        swatchBg = Color(0xFF050A14),
        swatchAccent = Color(0xFFFF5722),
        swatchSecondary = Color(0xFF38BDF8)
    ),
    CYBER(
        key = "cyber",
        label = "Cyber Amethyst",
        subtitle = "Violet · Neon Cyan",
        swatchBg = Color(0xFF07050F),
        swatchAccent = Color(0xFFA855F7),
        swatchSecondary = Color(0xFF22D3EE)
    ),
    AMBER(
        key = "amber",
        label = "Tactical Amber",
        subtitle = "Obsidian · Gold",
        swatchBg = Color(0xFF090704),
        swatchAccent = Color(0xFFF59E0B),
        swatchSecondary = Color(0xFF38BDF8)
    );

    companion object {
        fun fromKey(key: String?): AimUiTheme {
            return entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: EMERALD
        }
    }
}

data class AimThemeTokens(
    val theme: AimUiTheme,
    val isDark: Boolean,
    val canvas: Color,
    val panel: Color,
    val card: Color,
    val cardActive: Color,
    val input: Color,
    val consoleBg: Color,
    val borderHairline: Color,
    val borderStrong: Color,
    val accent: Color,
    val accentSecondary: Color,
    val accentFg: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val gridLine: Color,
    val auroraPrimary: Color,
    val auroraSecondary: Color,
    val statusOnline: Color,
    val statusWarning: Color,
    val statusError: Color
)

private val EmeraldTokens = AimThemeTokens(
    theme = AimUiTheme.EMERALD,
    isDark = true,
    canvas = Color(0xFF050505),
    panel = Color(0xFF080B0A),
    card = Color(0xFF0D1110),
    cardActive = Color(0xFF0A1D16),
    input = Color(0xFF0A0D0C),
    consoleBg = Color(0xFF040505),
    borderHairline = Color(0x14FFFFFF),
    borderStrong = Color(0x28FFFFFF),
    accent = Color(0xFF00FFA3),
    accentSecondary = Color(0xFF00B8FF),
    accentFg = Color(0xFF030705),
    textPrimary = Color(0xFFF3F4F6),
    textSecondary = Color(0xFF9CA3AF),
    textMuted = Color(0xFF6B7280),
    gridLine = Color(0x07FFFFFF),
    auroraPrimary = Color(0x1F00FFA3),
    auroraSecondary = Color(0x0D00B8FF),
    statusOnline = Color(0xFF00FFA3),
    statusWarning = Color(0xFFF59E0B),
    statusError = Color(0xFFEF4444)
)

private val OledTokens = AimThemeTokens(
    theme = AimUiTheme.OLED,
    isDark = true,
    canvas = Color(0xFF000000),
    panel = Color(0xFF020202),
    card = Color(0xFF0B0B0C),
    cardActive = Color(0xFF061B13),
    input = Color(0xFF070707),
    consoleBg = Color(0xFF000000),
    borderHairline = Color(0x18FFFFFF),
    borderStrong = Color(0x33FFFFFF),
    accent = Color(0xFF00FFA3),
    accentSecondary = Color(0xFF00B8FF),
    accentFg = Color(0xFF000000),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFA3A3A3),
    textMuted = Color(0xFF666666),
    gridLine = Color(0x05FFFFFF),
    auroraPrimary = Color.Transparent,
    auroraSecondary = Color.Transparent,
    statusOnline = Color(0xFF00FFA3),
    statusWarning = Color(0xFFF59E0B),
    statusError = Color(0xFFEF4444)
)

private val LightTokens = AimThemeTokens(
    theme = AimUiTheme.LIGHT,
    isDark = false,
    canvas = Color(0xFFF8FAFC),
    panel = Color(0xFFFFFFFF),
    card = Color(0xFFFFFFFF),
    cardActive = Color(0x14047857),
    input = Color(0xFFF1F5F9),
    consoleBg = Color(0xFFF1F5F9),
    borderHairline = Color(0xFFE2E8F0),
    borderStrong = Color(0xFFCBD5E1),
    accent = Color(0xFF047857),
    accentSecondary = Color(0xFF0369A1),
    accentFg = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF09090B),
    textSecondary = Color(0xFF334155),
    textMuted = Color(0xFF64748B),
    gridLine = Color(0x0A0F172A),
    auroraPrimary = Color(0x1210B981),
    auroraSecondary = Color(0x0A0369A1),
    statusOnline = Color(0xFF059669),
    statusWarning = Color(0xFFD97706),
    statusError = Color(0xFFDC2626)
)

private val NavyTokens = AimThemeTokens(
    theme = AimUiTheme.NAVY,
    isDark = true,
    canvas = Color(0xFF050A14),
    panel = Color(0xFF080F1E),
    card = Color(0xFF0B162C),
    cardActive = Color(0x1AFF5722),
    input = Color(0xFF070E1D),
    consoleBg = Color(0xFF081122),
    borderHairline = Color(0xFF1C305C),
    borderStrong = Color(0xFF2A4A7F),
    accent = Color(0xFFFF5722),
    accentSecondary = Color(0xFF38BDF8),
    accentFg = Color(0xFFFFFFFF),
    textPrimary = Color(0xFFE2E8F0),
    textSecondary = Color(0xFF94A3B8),
    textMuted = Color(0xFF64748B),
    gridLine = Color(0x0B3B82F6),
    auroraPrimary = Color(0x223B82F6),
    auroraSecondary = Color(0x12FF5722),
    statusOnline = Color(0xFF22C55E),
    statusWarning = Color(0xFFF59E0B),
    statusError = Color(0xFFEF4444)
)

private val CyberTokens = AimThemeTokens(
    theme = AimUiTheme.CYBER,
    isDark = true,
    canvas = Color(0xFF07050F),
    panel = Color(0xFF0D0918),
    card = Color(0xFF120D22),
    cardActive = Color(0x1FA855F7),
    input = Color(0xFF0C0918),
    consoleBg = Color(0xFF090613),
    borderHairline = Color(0x33A855F7),
    borderStrong = Color(0x6BA855F7),
    accent = Color(0xFFA855F7),
    accentSecondary = Color(0xFF22D3EE),
    accentFg = Color(0xFFFFFFFF),
    textPrimary = Color(0xFFF5F3FF),
    textSecondary = Color(0xFFB4A9D1),
    textMuted = Color(0xFF7C7299),
    gridLine = Color(0x0CA855F7),
    auroraPrimary = Color(0x29A855F7),
    auroraSecondary = Color(0x0F22D3EE),
    statusOnline = Color(0xFF34D399),
    statusWarning = Color(0xFFF59E0B),
    statusError = Color(0xFFF43F5E)
)

private val AmberTokens = AimThemeTokens(
    theme = AimUiTheme.AMBER,
    isDark = true,
    canvas = Color(0xFF090704),
    panel = Color(0xFF110D07),
    card = Color(0xFF181208),
    cardActive = Color(0x1AF59E0B),
    input = Color(0xFF110D06),
    consoleBg = Color(0xFF0D0A05),
    borderHairline = Color(0x2EF59E0B),
    borderStrong = Color(0x61F59E0B),
    accent = Color(0xFFF59E0B),
    accentSecondary = Color(0xFF38BDF8),
    accentFg = Color(0xFF120B02),
    textPrimary = Color(0xFFFEF3C7),
    textSecondary = Color(0xFFCBB890),
    textMuted = Color(0xFF8A7957),
    gridLine = Color(0x0AF59E0B),
    auroraPrimary = Color(0x21F59E0B),
    auroraSecondary = Color(0x0A38BDF8),
    statusOnline = Color(0xFF10B981),
    statusWarning = Color(0xFFF59E0B),
    statusError = Color(0xFFEF4444)
)

fun tokensFor(theme: AimUiTheme): AimThemeTokens = when (theme) {
    AimUiTheme.EMERALD -> EmeraldTokens
    AimUiTheme.OLED -> OledTokens
    AimUiTheme.LIGHT -> LightTokens
    AimUiTheme.NAVY -> NavyTokens
    AimUiTheme.CYBER -> CyberTokens
    AimUiTheme.AMBER -> AmberTokens
}

val LocalAimTokens = staticCompositionLocalOf { EmeraldTokens }

val InterFontFamily: FontFamily = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
    FontFamily(
        Font(
            resId = R.font.inter_regular,
            weight = FontWeight.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(400))
        ),
        Font(
            resId = R.font.inter_regular,
            weight = FontWeight.Medium,
            variationSettings = FontVariation.Settings(FontVariation.weight(500))
        ),
        Font(
            resId = R.font.inter_regular,
            weight = FontWeight.SemiBold,
            variationSettings = FontVariation.Settings(FontVariation.weight(600))
        ),
        Font(
            resId = R.font.inter_regular,
            weight = FontWeight.Bold,
            variationSettings = FontVariation.Settings(FontVariation.weight(700))
        )
    )
} else {
    FontFamily(Font(R.font.inter_regular, FontWeight.Normal))
}

val JetBrainsMonoFamily: FontFamily = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
    FontFamily(
        Font(
            resId = R.font.jetbrains_mono_regular,
            weight = FontWeight.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(400))
        ),
        Font(
            resId = R.font.jetbrains_mono_regular,
            weight = FontWeight.Medium,
            variationSettings = FontVariation.Settings(FontVariation.weight(500))
        ),
        Font(
            resId = R.font.jetbrains_mono_regular,
            weight = FontWeight.SemiBold,
            variationSettings = FontVariation.Settings(FontVariation.weight(600))
        ),
        Font(
            resId = R.font.jetbrains_mono_regular,
            weight = FontWeight.Bold,
            variationSettings = FontVariation.Settings(FontVariation.weight(700))
        )
    )
} else {
    FontFamily(Font(R.font.jetbrains_mono_regular, FontWeight.Normal))
}

private val AimTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.1).sp
    ),
    titleSmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.2.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelMedium = TextStyle(
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.3.sp
    ),
    labelSmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

@Composable
fun AimRecorderTheme(
    aimTheme: AimUiTheme = AimUiTheme.EMERALD,
    content: @Composable () -> Unit
) {
    val tokens = tokensFor(aimTheme)

    val colorScheme = if (tokens.isDark) {
        darkColorScheme(
            primary = tokens.accent,
            onPrimary = tokens.accentFg,
            primaryContainer = tokens.cardActive,
            onPrimaryContainer = tokens.accent,
            secondary = tokens.accentSecondary,
            onSecondary = tokens.accentFg,
            tertiary = tokens.statusOnline,
            background = tokens.canvas,
            onBackground = tokens.textPrimary,
            surface = tokens.panel,
            onSurface = tokens.textPrimary,
            surfaceVariant = tokens.card,
            onSurfaceVariant = tokens.textSecondary,
            outline = tokens.borderHairline,
            outlineVariant = tokens.borderStrong,
            error = tokens.statusError,
            onError = Color.White,
            errorContainer = Color(0x29EF4444),
            onErrorContainer = tokens.statusError
        )
    } else {
        lightColorScheme(
            primary = tokens.accent,
            onPrimary = tokens.accentFg,
            primaryContainer = tokens.cardActive,
            onPrimaryContainer = tokens.accent,
            secondary = tokens.accentSecondary,
            onSecondary = Color.White,
            tertiary = tokens.statusOnline,
            background = tokens.canvas,
            onBackground = tokens.textPrimary,
            surface = tokens.panel,
            onSurface = tokens.textPrimary,
            surfaceVariant = tokens.card,
            onSurfaceVariant = tokens.textSecondary,
            outline = tokens.borderHairline,
            outlineVariant = tokens.borderStrong,
            error = tokens.statusError,
            onError = Color.White,
            errorContainer = Color(0x1ADC2626),
            onErrorContainer = tokens.statusError
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !tokens.isDark
                WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !tokens.isDark
            }
        }
    }

    CompositionLocalProvider(LocalAimTokens provides tokens) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AimTypography,
            content = content
        )
    }
}

/**
 * Renders the signature aim-connect V4 40dp architectural grid and top radial aurora wash.
 */
@Composable
fun AimMatrixBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val tokens = LocalAimTokens.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.canvas)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stepPx = 40.dp.toPx()
            var x = 0f
            while (x <= size.width) {
                drawLine(
                    color = tokens.gridLine,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1f
                )
                x += stepPx
            }
            var y = 0f
            while (y <= size.height) {
                drawLine(
                    color = tokens.gridLine,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f
                )
                y += stepPx
            }

            if (tokens.auroraPrimary != Color.Transparent) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            tokens.auroraPrimary,
                            tokens.auroraSecondary,
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.5f, -40.dp.toPx()),
                        radius = size.width * 0.85f
                    )
                )
            }
        }
        content()
    }
}
