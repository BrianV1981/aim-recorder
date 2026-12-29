package com.aim.recorder.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.automirrored.outlined.MergeType
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aim.recorder.capture.CaptureStatus
import com.aim.recorder.capture.RecordingForegroundService
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.capture.RecordingTelemetryState
import com.aim.recorder.codec.StudioEditEngine
import com.aim.recorder.dsp.PreRollRingBuffer
import com.aim.recorder.security.VaultFilterPolicy
import com.aim.recorder.storage.AudioCodecProfile
import com.aim.recorder.storage.BookmarkPhotoHelper
import com.aim.recorder.storage.RecordedEntry
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.storage.RecordingStorageManager
import com.aim.recorder.ui.components.AimGlassCard
import com.aim.recorder.ui.components.AimInfoBubble
import com.aim.recorder.ui.components.AimMatrixButton
import com.aim.recorder.ui.components.AimMatrixChip
import com.aim.recorder.ui.components.AimMatrixOutlinedButton
import com.aim.recorder.ui.components.AimMonospacePill
import com.aim.recorder.ui.components.AimSectionLabel
import com.aim.recorder.ui.components.LiveWaveformCanvas
import com.aim.recorder.ui.theme.InterFontFamily
import com.aim.recorder.ui.theme.JetBrainsMonoFamily
import com.aim.recorder.ui.theme.LocalAimTokens
import com.aim.recorder.ui.theme.LocalMatrixScramblePulse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private enum class StudioEditorMode(val label: String) {
    TRIM("Trim"),
    CUT_MIDDLE("Cut Middle"),
    SPLICE("Splice / Merge")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceMemoStudioScreen(
    telemetry: RecordingTelemetryState,
    appConfig: RecorderAppConfig,
    storagePath: String,
    recordings: List<RecordedEntry>,
    vaultUnlocked: Boolean = false,
    initialEditPath: String? = null,
    onClearInitialEditPath: () -> Unit = {},
    onRecordingListChanged: () -> Unit = {},
    onExternalFlowLaunched: () -> Unit = {},
    onExternalFlowFinished: () -> Unit = {},
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalAimTokens.current
    val pulseGlobal = LocalMatrixScramblePulse.current
    val scope = rememberCoroutineScope()
    var memoTitle by remember { mutableStateOf("") }
    var customMarkLabel by remember { mutableStateOf("") }
    var pendingCaptureFile by remember { mutableStateOf<File?>(null) }

    var editorMode by remember { mutableStateOf(StudioEditorMode.TRIM) }
    var selectedClipPath by remember { mutableStateOf<String?>(null) }
    var rangeStartMs by remember { mutableLongStateOf(0L) }
    var rangeEndMs by remember { mutableLongStateOf(1_000L) }
    var spliceQueuePaths by remember { mutableStateOf<List<String>>(emptyList()) }
    var spliceTitleDraft by remember { mutableStateOf("") }
    var isEditingAudio by remember { mutableStateOf(false) }
    var editStatusMsg by remember { mutableStateOf<String?>(null) }
    var editStatusError by remember { mutableStateOf(false) }

    LaunchedEffect(recordings, vaultUnlocked) {
        val sanitized = VaultFilterPolicy.sanitizeStudioSelections(
            visibleEntries = recordings,
            selectedClipPath = selectedClipPath,
            spliceQueuePaths = spliceQueuePaths
        )
        if (sanitized.selectedClipPath != selectedClipPath) {
            selectedClipPath = sanitized.selectedClipPath
        }
        if (sanitized.spliceQueuePaths != spliceQueuePaths) {
            spliceQueuePaths = sanitized.spliceQueuePaths
        }
    }

    LaunchedEffect(initialEditPath, recordings) {
        if (!initialEditPath.isNullOrBlank()) {
            val isVisible = recordings.any { it.audioFile.absolutePath == initialEditPath }
            if (isVisible) {
                selectedClipPath = initialEditPath
                editorMode = StudioEditorMode.TRIM
            }
            onClearInitialEditPath()
        }
    }

    val recentEditable = remember(recordings) { recordings.take(12) }
    val selectedEntry = remember(recentEditable, selectedClipPath) {
        recentEditable.firstOrNull { it.audioFile.absolutePath == selectedClipPath }
            ?: recentEditable.firstOrNull()
    }
    val selectedDurationMs = (selectedEntry?.metadata?.durationMs ?: 10_000L).coerceAtLeast(1_000L)

    LaunchedEffect(selectedEntry?.audioFile?.absolutePath, selectedDurationMs) {
        rangeStartMs = 0L
        rangeEndMs = selectedDurationMs
    }

    val takeLiveEvidencePhoto = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        onExternalFlowFinished()
        val file = pendingCaptureFile
        pendingCaptureFile = null
        if (success && file != null && file.exists()) {
            BookmarkPhotoHelper.compressFileInPlace(file)
            val lbl = customMarkLabel.trim().ifEmpty { "Photo Evidence" }
            RecordingForegroundService.addBookmark(
                context = context,
                label = lbl,
                triggerHaptic = true,
                attachment = "file://${file.absolutePath}"
            )
            customMarkLabel = ""
        } else {
            file?.let { runCatching { it.delete() } }
        }
    }

    val isPreRollArmed = telemetry.status == CaptureStatus.PRE_ROLL_ARMED
    val isRecordingOrPaused = telemetry.status == CaptureStatus.RECORDING || telemetry.status == CaptureStatus.PAUSED
    val isActive = telemetry.status != CaptureStatus.IDLE
    val preRollSec = appConfig.resolvedPreRollDurationSec()
    val preRollRamMb = PreRollRingBuffer.estimatedMegabytes(
        AudioCodecProfile.AAC_M4A.defaultSampleRateHz,
        preRollSec
    )

    val quickMarkPresets = remember { listOf("Quote", "Address", "Action Item", "Follow-up") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        AimGlassCard(
            highlighted = isActive,
            accentBorder = if (isPreRollArmed) tokens.accentSecondary.copy(alpha = 0.6f) else null
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AimSectionLabel(
                    text = when {
                        isPreRollArmed -> "PRE-ROLL AUDIO DASHCAM ARMED"
                        isRecordingOrPaused -> "LIVE ${telemetry.sourceType?.wireValue ?: "CAPTURE"}"
                        else -> "FIELD VOICE MEMO STUDIO"
                    }
                )
                AimInfoBubble(
                    title = "Whisper-First Memo & Dashcam Pipeline",
                    body = "Field memos stream through the 80 Hz High-Pass Filter, Adaptive AGC, and Soft Limiter directly into 48 kbps AAC-LC (.m4a).\n\nPre-Roll Audio Dashcam continuously loops the last 30s, 60s, or 180s in RAM with zero flash storage wear until you tap Save Last Ns — retroactively encoding the buffered audio, stamping a Trigger Point bookmark, and continuing live."
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = if (isPreRollArmed) {
                    "${formatStudioDuration(telemetry.preRollBufferedMs)} / ${formatStudioDuration(telemetry.preRollCapacityMs)}"
                } else {
                    formatStudioDuration(telemetry.elapsedMs)
                },
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 34.sp,
                color = when {
                    isPreRollArmed -> tokens.accentSecondary
                    isRecordingOrPaused -> tokens.accent
                    else -> tokens.textPrimary
                }
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (isPreRollArmed) {
                    "ZERO DISK WRITES · ${String.format(Locale.US, "%.1f", preRollRamMb)} MB RAM · ${telemetry.audioSourceActive}"
                } else {
                    "OUT ${formatStudioDb(telemetry.outputRmsDb)} · AGC +${String.format(Locale.US, "%.1f", telemetry.appliedAgcGainDb)} dB · ${telemetry.codec.extension.uppercase(Locale.US)} · ${telemetry.activeInputDeviceLabel}"
                },
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = tokens.textMuted
            )

            Spacer(modifier = Modifier.height(14.dp))
            LiveWaveformCanvas(
                levels = telemetry.waveformBars,
                height = 76.dp,
                activeColor = when (telemetry.status) {
                    CaptureStatus.PAUSED -> tokens.statusWarning
                    CaptureStatus.PRE_ROLL_ARMED -> tokens.accentSecondary
                    else -> tokens.accent
                }
            )

            Spacer(modifier = Modifier.height(14.dp))
            when {
                !isActive -> {
                    OutlinedTextField(
                        value = memoTitle,
                        onValueChange = { memoTitle = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Memo Title (Optional)") }
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    AimMatrixButton(
                        text = "Start 1-Tap Field Memo",
                        icon = Icons.Outlined.Mic,
                        iconSize = 20.dp,
                        fontSize = 15.sp,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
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
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    AimMatrixOutlinedButton(
                        text = "Arm Audio Dashcam (${preRollSec}s RAM)",
                        icon = Icons.Outlined.History,
                        iconSize = 18.dp,
                        textColor = tokens.accentSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        onClick = {
                            if (!hasMicPermission) {
                                onRequestMicPermission()
                            } else {
                                RecordingForegroundService.armPreRoll(
                                    context = context,
                                    durationSeconds = preRollSec
                                )
                            }
                        }
                    )
                }

                isPreRollArmed -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AimMatrixButton(
                            text = "Save Last ${preRollSec}s",
                            icon = Icons.Outlined.Save,
                            iconSize = 17.dp,
                            containerColor = tokens.accentSecondary,
                            contentColor = tokens.accentFg,
                            fontSize = 13.sp,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1.3f),
                            onClick = {
                                RecordingForegroundService.savePreRoll(
                                    context = context,
                                    memoSlug = memoTitle.trim().ifEmpty { "preroll_memo" },
                                    triggerLabel = "Pre-Roll Trigger"
                                )
                            }
                        )
                        AimMatrixOutlinedButton(
                            text = "Disarm",
                            icon = Icons.Outlined.Stop,
                            iconSize = 16.dp,
                            textColor = tokens.statusError,
                            fontSize = 12.sp,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(0.9f),
                            onClick = { RecordingForegroundService.stopRecording(context) }
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Incoming phone & VoIP calls automatically preempt Dashcam mode so calls always capture cleanly.",
                        fontFamily = InterFontFamily,
                        fontSize = 11.sp,
                        color = tokens.textMuted
                    )
                }

                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AimMatrixOutlinedButton(
                            text = if (telemetry.status == CaptureStatus.PAUSED) "Resume" else "Pause",
                            icon = if (telemetry.status == CaptureStatus.PAUSED) {
                                Icons.Outlined.PlayArrow
                            } else {
                                Icons.Outlined.Pause
                            },
                            fontSize = 12.sp,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                            onClick = { RecordingForegroundService.togglePause(context) }
                        )

                        AimMatrixButton(
                            text = "Stop & Save",
                            icon = Icons.Outlined.Stop,
                            iconSize = 16.dp,
                            containerColor = tokens.statusError,
                            contentColor = Color.White,
                            fontSize = 12.sp,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                            onClick = { RecordingForegroundService.stopRecording(context) }
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (appConfig.shakeToMarkEnabled) {
                            AimMonospacePill(
                                text = "SHAKE-TO-MARK (${appConfig.resolvedShakeSensitivity().label.uppercase(Locale.US)})",
                                accentColor = tokens.accentSecondary,
                                leadingDot = true,
                                pulsing = telemetry.status == CaptureStatus.RECORDING
                            )
                        }
                        if (appConfig.silenceSkipEnabled && telemetry.sourceType == RecordingSourceType.VOICE_MEMO) {
                            AimMonospacePill(
                                text = if (telemetry.vadSkippingActive) {
                                    "VAD SKIPPING · ${formatStudioDuration(telemetry.vadSkippedMs)} TRIMMED"
                                } else {
                                    "VAD ACTIVE · ${formatStudioDuration(telemetry.vadSkippedMs)} TRIMMED"
                                },
                                accentColor = if (telemetry.vadSkippingActive) tokens.statusWarning else tokens.statusOnline,
                                leadingDot = true,
                                pulsing = telemetry.vadSkippingActive
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    AimMatrixOutlinedButton(
                        text = "Snap Timestamped Evidence Photo",
                        icon = Icons.Outlined.PhotoCamera,
                        iconSize = 17.dp,
                        textColor = tokens.accentSecondary,
                        fontSize = 12.sp,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            runCatching {
                                val pending = BookmarkPhotoHelper.createPendingCapture(context)
                                pendingCaptureFile = pending.file
                                onExternalFlowLaunched()
                                takeLiveEvidencePhoto.launch(pending.contentUri)
                            }.onFailure {
                                onExternalFlowFinished()
                            }
                        }
                    )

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
                            AimMatrixChip(
                                label = "+ $preset",
                                selected = false,
                                shape = RoundedCornerShape(999.dp),
                                accentColor = tokens.accentSecondary,
                                onClick = {
                                    RecordingForegroundService.addBookmark(context, preset, triggerHaptic = true)
                                }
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
                                pulseGlobal()
                                RecordingForegroundService.addBookmark(
                                    context = context,
                                    label = customMarkLabel.trim().ifEmpty { null },
                                    triggerHaptic = true
                                )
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
                                val photoTag = if (!mark.attachment.isNullOrBlank()) " · PHOTO" else ""
                                AimMonospacePill(
                                    text = "${formatStudioDuration(mark.offsetMs)} · ${mark.label}$photoTag",
                                    accentColor = if (!mark.attachment.isNullOrBlank()) tokens.accentSecondary else tokens.accent
                                )
                            }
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AimSectionLabel(text = "Clip Editor & Splicer")
                AimInfoBubble(
                    title = "Non-Destructive Copy-on-Edit",
                    body = "Trim edges, cut out middle dead sections, or splice multiple recordings together with smooth crossfades. Every edit saves a brand-new derived recording with remapped bookmark timestamps and a fresh provenance seal — originals are never overwritten."
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            AimMonospacePill(
                text = "COPY-ON-EDIT · ORIGINALS STAY SEALED",
                accentColor = tokens.statusOnline
            )
            Spacer(modifier = Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StudioEditorMode.entries.forEach { mode ->
                    AimMatrixChip(
                        label = mode.label,
                        selected = editorMode == mode,
                        accentColor = tokens.accentSecondary,
                        onClick = {
                            editorMode = mode
                            editStatusMsg = null
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            if (recentEditable.isEmpty()) {
                Text(
                    text = "Record at least one memo or call to trim, cut, or splice clips here.",
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                    color = tokens.textMuted
                )
            } else if (editorMode != StudioEditorMode.SPLICE) {
                Text(
                    text = "SOURCE CLIP",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = tokens.textMuted
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    recentEditable.take(6).forEach { entry ->
                        val label = (entry.metadata?.contactName?.takeIf { it.isNotBlank() }
                            ?: entry.audioFile.nameWithoutExtension).take(20)
                        val isSel = selectedEntry?.audioFile?.absolutePath == entry.audioFile.absolutePath
                        AimMatrixChip(
                            label = label,
                            selected = isSel,
                            onClick = { selectedClipPath = entry.audioFile.absolutePath }
                        )
                    }
                }

                if (selectedEntry != null) {
                    val durMs = selectedDurationMs
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = if (editorMode == StudioEditorMode.TRIM) {
                            "KEEP RANGE: ${formatStudioDuration(rangeStartMs)} → ${formatStudioDuration(rangeEndMs)} (${formatStudioDuration((rangeEndMs - rangeStartMs).coerceAtLeast(0L))})"
                        } else {
                            "REMOVE MIDDLE: ${formatStudioDuration(rangeStartMs)} → ${formatStudioDuration(rangeEndMs)} (keeps ${formatStudioDuration((durMs - (rangeEndMs - rangeStartMs)).coerceAtLeast(0L))})"
                        },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = tokens.accent
                    )
                    Slider(
                        value = rangeStartMs.toFloat().coerceIn(0f, durMs.toFloat()),
                        onValueChange = { v ->
                            val next = v.toLong().coerceIn(0L, (rangeEndMs - 500L).coerceAtLeast(0L))
                            rangeStartMs = next
                        },
                        valueRange = 0f..durMs.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = tokens.accent,
                            activeTrackColor = tokens.accent
                        )
                    )
                    Slider(
                        value = rangeEndMs.toFloat().coerceIn(0f, durMs.toFloat()),
                        onValueChange = { v ->
                            val next = v.toLong().coerceIn((rangeStartMs + 500L).coerceAtMost(durMs), durMs)
                            rangeEndMs = next
                        },
                        valueRange = 0f..durMs.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = tokens.accentSecondary,
                            activeTrackColor = tokens.accentSecondary
                        )
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    AimMatrixButton(
                        text = when {
                            isEditingAudio -> "Encoding Derived Clip..."
                            editorMode == StudioEditorMode.TRIM -> "Save Trimmed Copy"
                            else -> "Save Middle-Cut Copy"
                        },
                        icon = Icons.Outlined.ContentCut,
                        enabled = !isEditingAudio && rangeEndMs > rangeStartMs,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            isEditingAudio = true
                            editStatusMsg = null
                            val target = selectedEntry
                            val start = rangeStartMs
                            val end = rangeEndMs
                            val modeSnapshot = editorMode
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    val sm = RecordingStorageManager(File(storagePath))
                                    if (modeSnapshot == StudioEditorMode.TRIM) {
                                        StudioEditEngine.trimRecording(context, sm, target, start, end, appConfig)
                                    } else {
                                        StudioEditEngine.cutRecordingRange(context, sm, target, start, end, appConfig)
                                    }
                                }
                                editStatusMsg = res.message
                                editStatusError = !res.success
                                isEditingAudio = false
                                if (res.success) onRecordingListChanged()
                            }
                        }
                    )
                }
            } else {
                Text(
                    text = "TAP 2+ CLIPS IN JOIN ORDER (${spliceQueuePaths.size} SELECTED)",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = tokens.accentSecondary
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    recentEditable.take(8).forEach { entry ->
                        val path = entry.audioFile.absolutePath
                        val orderIdx = spliceQueuePaths.indexOf(path)
                        val shortName = (entry.metadata?.contactName?.takeIf { it.isNotBlank() }
                            ?: entry.audioFile.nameWithoutExtension).take(18)
                        val chipText = if (orderIdx >= 0) "#${orderIdx + 1} $shortName" else shortName
                        AimMatrixChip(
                            label = chipText,
                            selected = orderIdx >= 0,
                            accentColor = tokens.accentSecondary,
                            onClick = {
                                spliceQueuePaths = if (orderIdx >= 0) {
                                    spliceQueuePaths.filterNot { it == path }
                                } else {
                                    spliceQueuePaths + path
                                }
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = spliceTitleDraft,
                    onValueChange = { spliceTitleDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Spliced Clip Title (Optional)") }
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AimMatrixOutlinedButton(
                        text = "Clear",
                        enabled = !isEditingAudio && spliceQueuePaths.isNotEmpty(),
                        modifier = Modifier.weight(0.6f),
                        onClick = { spliceQueuePaths = emptyList() }
                    )
                    AimMatrixButton(
                        text = if (isEditingAudio) "Splicing..." else "Splice ${spliceQueuePaths.size} Clips",
                        icon = Icons.AutoMirrored.Outlined.MergeType,
                        enabled = !isEditingAudio && spliceQueuePaths.size >= 2,
                        modifier = Modifier.weight(1.4f),
                        onClick = {
                            val orderedEntries = spliceQueuePaths.mapNotNull { p ->
                                recordings.firstOrNull { it.audioFile.absolutePath == p }
                            }
                            if (orderedEntries.size < 2) return@AimMatrixButton
                            isEditingAudio = true
                            editStatusMsg = null
                            val titleSnap = spliceTitleDraft
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    val sm = RecordingStorageManager(File(storagePath))
                                    StudioEditEngine.spliceRecordings(context, sm, orderedEntries, titleSnap, appConfig)
                                }
                                editStatusMsg = res.message
                                editStatusError = !res.success
                                isEditingAudio = false
                                if (res.success) {
                                    spliceQueuePaths = emptyList()
                                    spliceTitleDraft = ""
                                    onRecordingListChanged()
                                }
                            }
                        }
                    )
                }
            }

            editStatusMsg?.let { msg ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = msg,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = if (editStatusError) tokens.statusError else tokens.statusOnline
                )
            }
        }

        AimGlassCard {
            AimSectionLabel(text = "Instant Capture Triggers")
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "• Home Screen Widgets: Long-press launcher → Widgets → A.I.M. Recorder for 1×1 instant mic toggle or 4×1 live Memo / +Mark / Pre-Roll bar.\n• Quick Settings Tile: Swipe down shade → Edit → add 'A.I.M. Memo'.\n• Shake-to-Mark: Shake handset mid-call or mid-memo for a haptic bookmark without looking at the screen.",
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
