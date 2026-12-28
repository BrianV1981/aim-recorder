package com.aim.recorder

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.aim.recorder.storage.AudioCodecProfile
import com.aim.recorder.storage.SidecarStorageContract
import com.aim.recorder.ui.components.AimGlassCard
import com.aim.recorder.ui.components.AimInfoBubble
import com.aim.recorder.ui.components.AimMonospacePill
import com.aim.recorder.ui.components.AimSectionLabel
import com.aim.recorder.ui.components.AimThemeSwatchGrid
import com.aim.recorder.ui.components.LiveWaveformCanvas
import com.aim.recorder.ui.theme.AimMatrixBackground
import com.aim.recorder.ui.theme.AimRecorderTheme
import com.aim.recorder.ui.theme.AimUiTheme
import com.aim.recorder.ui.theme.InterFontFamily
import com.aim.recorder.ui.theme.JetBrainsMonoFamily
import com.aim.recorder.ui.theme.LocalAimTokens

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            var currentTheme by remember { mutableStateOf(AimUiTheme.EMERALD) }
            AimRecorderTheme(aimTheme = currentTheme) {
                AimRecorderBootstrapScreen(
                    currentTheme = currentTheme,
                    onThemeSelected = { currentTheme = it }
                )
            }
        }
    }
}

@Composable
private fun AimRecorderBootstrapScreen(
    currentTheme: AimUiTheme,
    onThemeSelected: (AimUiTheme) -> Unit
) {
    val tokens = LocalAimTokens.current
    val previewWaveform = remember {
        listOf(
            0.12f, 0.24f, 0.52f, 0.78f, 0.61f, 0.34f, 0.19f, 0.45f,
            0.84f, 0.92f, 0.68f, 0.41f, 0.28f, 0.56f, 0.73f, 0.49f,
            0.22f, 0.36f, 0.64f, 0.81f, 0.53f, 0.27f, 0.15f, 0.10f
        )
    }
    val defaultCodec = AudioCodecProfile.DEFAULT

    AimMatrixBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "A.I.M. Recorder",
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "Sovereign Call · VoIP · Field Memo",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = tokens.textMuted
                    )
                }
                AimMonospacePill(
                    text = "v0.1.0 CORE",
                    accentColor = tokens.accent,
                    leadingDot = true,
                    pulsing = true
                )
            }

            AimGlassCard(highlighted = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AimSectionLabel(text = "Whisper-First DSP & Codec")
                    AimInfoBubble(
                        title = "Non-Root Bluetooth Limitation",
                        body = "Android 10-15 restricts two-way Bluetooth SCO call recording for non-root apps. " +
                            "Use handset earpiece or speakerphone for clearest far-end capture with Adaptive AGC."
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                LiveWaveformCanvas(levels = previewWaveform)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "80 Hz HPF → Adaptive AGC (+6..+20 dB) → Soft Limiter",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = tokens.accent
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Default Codec: ${defaultCodec.displayLabel} (${defaultCodec.defaultBitrateBps / 1000} kbps · ${defaultCodec.defaultSampleRateHz / 1000} kHz)",
                    fontFamily = InterFontFamily,
                    fontSize = 13.sp,
                    color = tokens.textSecondary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Storage: ${SidecarStorageContract.CANONICAL_RELATIVE_DIR}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = tokens.textMuted
                )
            }

            AimGlassCard {
                AimSectionLabel(text = "Emerald Matrix Theme")
                Spacer(modifier = Modifier.height(10.dp))
                AimThemeSwatchGrid(
                    selectedTheme = currentTheme,
                    onSelect = onThemeSelected
                )
            }
        }
    }
}
