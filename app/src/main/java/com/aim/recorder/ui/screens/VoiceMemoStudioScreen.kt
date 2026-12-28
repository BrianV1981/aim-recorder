package com.aim.recorder.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aim.recorder.capture.CaptureStatus
import com.aim.recorder.capture.RecordingForegroundService
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.capture.RecordingTelemetryState
import com.aim.recorder.ui.components.AimGlassCard
import com.aim.recorder.ui.components.AimInfoBubble
import com.aim.recorder.ui.components.AimMonospacePill
import com.aim.recorder.ui.components.AimSectionLabel
import com.aim.recorder.ui.components.LiveWaveformCanvas
import com.aim.recorder.ui.theme.InterFontFamily
import com.aim.recorder.ui.theme.JetBrainsMonoFamily
import com.aim.recorder.ui.theme.LocalAimTokens
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceMemoStudioScreen(
    telemetry: RecordingTelemetryState,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalAimTokens.current
    var memoTitle by remember { mutableStateOf("") }
    var customMarkLabel by remember { mutableStateOf("") }
    val isActive = telemetry.status != CaptureStatus.IDLE

    val quickMarkPresets = remember { listOf("Quote", "Address", "Action Item", "Follow-up") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        AimGlassCard(highlighted = isActive) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AimSectionLabel(
                    text = if (isActive) "LIVE ${telemetry.sourceType?.wireValue ?: "CAPTURE"}" else "FIELD VOICE MEMO STUDIO"
                )
                AimInfoBubble(
                    title = "Whisper-First Memo Pipeline",
                    body = "Field memos stream through the 80 Hz High-Pass Filter, Adaptive AGC, and Soft Limiter directly into 48 kbps AAC-LC (.m4a) with timestamped bookmarks inside .props JSON so aim-mobile-backup ships them straight into your Daily Notes."
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = formatStudioDuration(telemetry.elapsedMs),
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 36.sp,
                color = if (isActive) tokens.accent else tokens.textPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "OUT ${formatStudioDb(telemetry.outputRmsDb)} · AGC +${String.format(Locale.US, "%.1f", telemetry.appliedAgcGainDb)} dB · ${telemetry.audioSourceActive}",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = tokens.textMuted
            )

            Spacer(modifier = Modifier.height(14.dp))
            LiveWaveformCanvas(
                levels = telemetry.waveformBars,
                height = 76.dp,
                activeColor = if (telemetry.status == CaptureStatus.PAUSED) tokens.statusWarning else tokens.accent
            )

            Spacer(modifier = Modifier.height(14.dp))
            if (!isActive) {
                OutlinedTextField(
                    value = memoTitle,
                    onValueChange = { memoTitle = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Memo Title (Optional)") }
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = {
                        if (!hasMicPermission) {
                            onRequestMicPermission()
                        } else {
                            RecordingForegroundService.startRecording(
                                context = context,
                                sourceType = RecordingSourceType.VOICE_MEMO,
                                memoSlug = memoTitle.trim().ifEmpty { "field_memo" }
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accent,
                        contentColor = tokens.accentFg
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Start 1-Tap Field Memo",
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { RecordingForegroundService.togglePause(context) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = if (telemetry.status == CaptureStatus.PAUSED) {
                                Icons.Outlined.PlayArrow
                            } else {
                                Icons.Outlined.Pause
                            },
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (telemetry.status == CaptureStatus.PAUSED) "Resume" else "Pause", fontSize = 12.sp)
                    }

                    Button(
                        onClick = { RecordingForegroundService.stopRecording(context) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.statusError,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Stop & Save", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "LIVE BOOKMARK STAMPS",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = tokens.accent
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickMarkPresets.forEach { preset ->
                        Text(
                            text = "+ $preset",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = tokens.accentSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(tokens.input)
                                .border(1.dp, tokens.accentSecondary.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                                .clickable {
                                    RecordingForegroundService.addBookmark(context, preset)
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customMarkLabel,
                        onValueChange = { customMarkLabel = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("Custom Bookmark Label") }
                    )
                    OutlinedButton(
                        onClick = {
                            RecordingForegroundService.addBookmark(context, customMarkLabel.trim().ifEmpty { null })
                            customMarkLabel = ""
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Outlined.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }

                if (telemetry.bookmarks.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        telemetry.bookmarks.forEach { mark ->
                            AimMonospacePill(
                                text = "${formatStudioDuration(mark.offsetMs)} · ${mark.label}",
                                accentColor = tokens.accent
                            )
                        }
                    }
                }
            }

            telemetry.lastCompletedSummary?.let { summary ->
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = summary,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = tokens.statusOnline
                )
            }
            telemetry.lastError?.let { err ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = err,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = tokens.statusError
                )
            }
        }

        AimGlassCard {
            AimSectionLabel(text = "Quick Settings Tile")
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Swipe down your Samsung Quick Settings panel → tap Edit → drag the 'A.I.M. Memo' tile to your top bar for 1-tap field memos from any screen.",
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                color = tokens.textSecondary,
                lineHeight = 18.sp
            )
        }
    }
}

private fun formatStudioDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L)
}

private fun formatStudioDb(db: Float): String {
    return if (db <= -95f) "-inf dB" else String.format(Locale.US, "%.1f dB", db)
}
