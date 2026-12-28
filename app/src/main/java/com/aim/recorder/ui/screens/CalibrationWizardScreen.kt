package com.aim.recorder.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aim.recorder.calibration.AudioCalibrationRunner
import com.aim.recorder.calibration.CalibrationGrade
import com.aim.recorder.calibration.CalibrationProgress
import com.aim.recorder.calibration.CalibrationRecommendation
import com.aim.recorder.capture.AimCallListenerService
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.ui.components.AimGlassCard
import com.aim.recorder.ui.components.AimInfoBubble
import com.aim.recorder.ui.components.AimMonospacePill
import com.aim.recorder.ui.components.AimSectionLabel
import com.aim.recorder.ui.components.LiveWaveformCanvas
import com.aim.recorder.ui.theme.InterFontFamily
import com.aim.recorder.ui.theme.JetBrainsMonoFamily
import com.aim.recorder.ui.theme.LocalAimTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class HandsetReadinessState(
    val hasMicPermission: Boolean,
    val hasPhoneStatePermission: Boolean,
    val hasNotificationsPermission: Boolean,
    val hasAllFilesAccess: Boolean,
    val isBatteryUnrestricted: Boolean,
    val isAccessibilityLive: Boolean,
    val storagePathLabel: String,
    val isCanonicalPublicStorage: Boolean
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalibrationWizardScreen(
    readiness: HandsetReadinessState,
    appConfig: RecorderAppConfig,
    isCaptureBusy: Boolean,
    onRequestRuntimePermissions: () -> Unit,
    onApplyProfile: (RecorderAppConfig) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalAimTokens.current
    val scope = rememberCoroutineScope()

    var isRunning by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<CalibrationProgress?>(null) }
    var liveLevels by remember { mutableStateOf(List(24) { 0.05f }) }
    var recommendation by remember { mutableStateOf<CalibrationRecommendation?>(null) }
    var appliedBanner by remember { mutableStateOf(false) }
    var adbCopied by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        AimGlassCard(highlighted = isRunning) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AimSectionLabel(text = "Audio Calibration Wizard")
                AimInfoBubble(
                    title = "How Handset Calibration Works",
                    body = "Tests Voice Recognition, Voice Communication, Standard Mic, and Unprocessed sources on your exact handset for ~10 seconds. Speak a few normal words and pause briefly between sentences so the analyzer measures real SNR, noise floor, and clipping."
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Empirically benchmarks all 4 Android AudioSources on this phone and recommends the clearest source + Adaptive AGC gain.",
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                color = tokens.textSecondary
            )

            if (isRunning && progress != null) {
                val p = progress!!
                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { p.stepIndex.toFloat() / p.totalSteps.toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                    color = tokens.accent
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Step ${p.stepIndex}/${p.totalSteps}: ${p.phaseLabel}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = tokens.accent
                )
                Spacer(modifier = Modifier.height(8.dp))
                LiveWaveformCanvas(levels = liveLevels, height = 52.dp)
            }

            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = {
                    if (!readiness.hasMicPermission) {
                        onRequestRuntimePermissions()
                        return@Button
                    }
                    isRunning = true
                    appliedBanner = false
                    recommendation = null
                    scope.launch {
                        val runner = AudioCalibrationRunner()
                        val rec = withContext(Dispatchers.IO) {
                            runner.runSweep { p ->
                                scope.launch(Dispatchers.Main) {
                                    progress = p
                                    liveLevels = (liveLevels.drop(1) + p.liveLevel)
                                }
                            }
                        }
                        recommendation = rec
                        isRunning = false
                    }
                },
                enabled = !isRunning && !isCaptureBusy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accent,
                    contentColor = tokens.accentFg
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        isRunning -> "Calibrating Handset..."
                        isCaptureBusy -> "Stop Active Recording First"
                        else -> "Run 10-Second Calibration Sweep"
                    },
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Bold
                )
            }

            recommendation?.let { rec ->
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = rec.summary,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = tokens.statusOnline
                )
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rec.rankedResults.forEachIndexed { idx, res ->
                        val gradeColor = when (res.grade) {
                            CalibrationGrade.EXCELLENT -> tokens.statusOnline
                            CalibrationGrade.GOOD -> tokens.accentSecondary
                            CalibrationGrade.FAIR -> tokens.statusWarning
                            CalibrationGrade.POOR -> tokens.statusError
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (idx == 0) tokens.cardActive else tokens.input)
                                .border(
                                    1.dp,
                                    if (idx == 0) tokens.accent else tokens.borderHairline,
                                    RoundedCornerShape(10.dp)
                                )
                                .padding(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "#${idx + 1} ${res.source.displayName}",
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = tokens.textPrimary
                                )
                                AimMonospacePill(text = res.grade.name, accentColor = gradeColor)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "SNR ${String.format(Locale.US, "%.1f", res.snrDb)} dB · Speech ${String.format(Locale.US, "%.1f", res.signalRmsDb)} dBFS · Clip ${String.format(Locale.US, "%.2f", res.clippingRatio * 100f)}% · AGC +${res.recommendedAgcDb} dB",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = tokens.textMuted
                            )
                            Text(
                                text = res.rationale,
                                fontFamily = InterFontFamily,
                                fontSize = 11.sp,
                                color = tokens.textSecondary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        onApplyProfile(
                            appConfig.copy(
                                audioSource = rec.recommendedSource.wireName,
                                agcMaxGainDb = rec.recommendedAgcDb
                            )
                        )
                        appliedBanner = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (appliedBanner) {
                            "Applied ${rec.recommendedSource.displayName} (+${rec.recommendedAgcDb} dB)"
                        } else {
                            "Apply Recommended Profile (${rec.recommendedSource.displayName})"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Single-APK Call Capture Readiness & ADB 1-liner
        AimGlassCard {
            AimSectionLabel(text = "Single-APK Call Capture Setup")
            Spacer(modifier = Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onRequestRuntimePermissions,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    val granted = readiness.hasMicPermission && readiness.hasPhoneStatePermission && readiness.hasNotificationsPermission
                    Text(
                        text = if (granted) "Mic & Phone OK" else "Grant Mic & Phone",
                        fontSize = 12.sp,
                        color = if (granted) tokens.statusOnline else tokens.accent
                    )
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                            runCatching { context.startActivity(intent) }
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = if (readiness.hasAllFilesAccess) "All Files OK" else "Grant All Files",
                            fontSize = 12.sp,
                            color = if (readiness.hasAllFilesAccess) tokens.statusOnline else tokens.statusWarning
                        )
                    }
                }

                OutlinedButton(
                    onClick = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = if (readiness.isAccessibilityLive) "Accessibility OK" else "Enable Accessibility",
                        fontSize = 12.sp,
                        color = if (readiness.isAccessibilityLive) tokens.statusOnline else tokens.statusWarning
                    )
                }

                OutlinedButton(
                    onClick = {
                        val intent = Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:${context.packageName}")
                        )
                        runCatching { context.startActivity(intent) }
                    },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = if (readiness.isBatteryUnrestricted) "Battery Unrestricted" else "Exempt Battery",
                        fontSize = 12.sp,
                        color = if (readiness.isBatteryUnrestricted) tokens.statusOnline else tokens.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(tokens.consoleBg)
                    .border(1.dp, tokens.borderHairline, RoundedCornerShape(10.dp))
                    .clickable {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(
                            ClipData.newPlainText("ADB Accessibility Command", AimCallListenerService.ADB_ENABLE_COMMAND)
                        )
                        adbCopied = true
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (adbCopied) "COPIED ADB 1-LINER" else "1-COMMAND ADB ACCESSIBILITY",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.sp,
                        color = tokens.accent
                    )
                    Text(
                        text = AimCallListenerService.ADB_ENABLE_COMMAND,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = tokens.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "Copy ADB command",
                    tint = tokens.accentSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
