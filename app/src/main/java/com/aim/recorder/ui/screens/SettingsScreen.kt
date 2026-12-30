package com.aim.recorder.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aim.recorder.calibration.AudioSourceCandidate
import com.aim.recorder.capture.AudioInputRouter
import com.aim.recorder.capture.OneShotLocationResolver
import com.aim.recorder.capture.RecordingStateBus
import com.aim.recorder.capture.RuleFilterMode
import com.aim.recorder.capture.ShakeSensitivity
import com.aim.recorder.capture.WearCompanionBridgeService
import com.aim.recorder.codec.OpusOggEncoder
import com.aim.recorder.dsp.PreRollRingBuffer
import com.aim.recorder.dsp.SilenceSkipVadConfig
import com.aim.recorder.security.ChainVerificationReport
import com.aim.recorder.security.ProvenanceChainLedger
import com.aim.recorder.security.StandaloneSyncCoordinator
import com.aim.recorder.security.SyncDestinationType
import com.aim.recorder.storage.AudioCodecProfile
import com.aim.recorder.storage.InputDevicePreference
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.storage.RecordingStorageManager
import com.aim.recorder.storage.SidecarStorageContract
import com.aim.recorder.ui.components.AimCoffeeSupportCard
import com.aim.recorder.ui.components.AimGlassCard
import com.aim.recorder.ui.components.AimInfoBubble
import com.aim.recorder.ui.components.AimMatrixButton
import com.aim.recorder.ui.components.AimMatrixChip
import com.aim.recorder.ui.components.AimMonospacePill
import com.aim.recorder.ui.components.AimSectionLabel
import com.aim.recorder.ui.components.AimSovereignHeroCard
import com.aim.recorder.ui.components.AimThemeSwatchGrid
import com.aim.recorder.ui.theme.AimMatrixScramble
import com.aim.recorder.ui.theme.AimScrambleText
import com.aim.recorder.ui.theme.AimUiTheme
import com.aim.recorder.ui.theme.InterFontFamily
import com.aim.recorder.ui.theme.JetBrainsMonoFamily
import com.aim.recorder.ui.theme.LocalAimTokens
import com.aim.recorder.ui.theme.LocalMatrixScramblePulse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    storagePath: String,
    appConfig: RecorderAppConfig,
    onConfigChanged: (RecorderAppConfig) -> Unit
) {
    val tokens = LocalAimTokens.current
    val pulseGlobal = LocalMatrixScramblePulse.current
    val tabs = remember { listOf("Capture", "DSP", "Vault", "Guide") }
    var selectedTab by remember { mutableIntStateOf(0) }
    var subTabPressTick by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 4-Tab Rail
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(tokens.panel)
                .border(1.dp, tokens.borderHairline, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            tabs.forEachIndexed { idx, label ->
                val active = selectedTab == idx
                AimScrambleText(
                    text = label.uppercase(),
                    triggerKey = if (active) subTabPressTick else 0,
                    color = if (active) tokens.accentFg else tokens.textMuted,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    maxLines = 1,
                    scrambleOnTap = false,
                    scrambleOnMount = false,
                    stepIncrement = AimMatrixScramble.BUTTON_STEP,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (active) tokens.accent else tokens.panel)
                        .clickable {
                            selectedTab = idx
                            subTabPressTick++
                            pulseGlobal()
                        }
                        .padding(vertical = 8.dp)
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (selectedTab) {
                0 -> CaptureSettingsTab(appConfig, onConfigChanged)
                1 -> DspSettingsTab(appConfig, onConfigChanged)
                2 -> VaultAndRulesSettingsTab(storagePath, appConfig, onConfigChanged)
                else -> GuideAndThemeTab(appConfig, onConfigChanged)
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaptureSettingsTab(
    appConfig: RecorderAppConfig,
    onConfigChanged: (RecorderAppConfig) -> Unit
) {
    val tokens = LocalAimTokens.current
    val context = LocalContext.current
    var detectedMics by remember { mutableStateOf(AudioInputRouter.listInputDevices(context)) }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.any { it }
        onConfigChanged(appConfig.copy(optInGeotagging = granted))
    }
    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onConfigChanged(appConfig.copy(wearCompanionBridgeEnabled = granted))
        if (granted) {
            WearCompanionBridgeService.start(context)
        }
    }

    AimGlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AimSectionLabel(text = "Call & VoIP Capture")
            AimInfoBubble(
                title = "Non-Root Bluetooth Limitation",
                body = "Android 10-15 restricts two-way Bluetooth SCO call recording for non-root apps. Handset earpiece or speakerphone delivers full two-way clarity boosted by Adaptive AGC."
            )
        }
        Spacer(modifier = Modifier.height(8.dp))

        SettingSwitchRow(
            title = "Auto-Record Cellular Calls",
            subtitle = "Triggers via TelephonyCallback + post-hangup CallLog caller ID enrichment",
            checked = appConfig.autoRecordCellular,
            onCheckedChange = { onConfigChanged(appConfig.copy(autoRecordCellular = it)) }
        )
        SettingSwitchRow(
            title = "Auto-Record VoIP Calls",
            subtitle = "WhatsApp, Signal, Teams, Zoom, Telegram, Google Meet",
            checked = appConfig.autoRecordVoip,
            onCheckedChange = { onConfigChanged(appConfig.copy(autoRecordVoip = it)) }
        )
        SettingSwitchRow(
            title = "Group Feed by Date",
            subtitle = "Show TODAY / YESTERDAY / calendar day dividers in Recordings Feed",
            checked = appConfig.groupFeedByDate,
            onCheckedChange = { onConfigChanged(appConfig.copy(groupFeedByDate = it)) }
        )

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "AUDIO SOURCE PROFILE",
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.sp,
            color = tokens.textMuted
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AudioSourceCandidate.entries.forEach { candidate ->
                val selected = appConfig.resolvedAudioSource() == candidate
                AimMatrixChip(
                    label = candidate.displayName,
                    selected = selected,
                    onClick = { onConfigChanged(appConfig.copy(audioSource = candidate.wireName)) }
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "MINIMUM CALL DURATION FILTER",
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.sp,
            color = tokens.textMuted
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0L to "Off", 3_000L to "3s", 5_000L to "5s", 10_000L to "10s").forEach { (ms, label) ->
                val selected = appConfig.minDurationMs == ms
                AimMatrixChip(
                    label = label,
                    selected = selected,
                    onClick = { onConfigChanged(appConfig.copy(minDurationMs = ms)) }
                )
            }
        }
    }

    AimGlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AimSectionLabel(text = "Instant Capture Triggers")
            AimInfoBubble(
                title = "Pre-Roll, Shake-to-Mark & Automation",
                body = "Pre-Roll Audio Dashcam loops PCM-16 in RAM (zero flash wear) until you tap Save. Shake-to-Mark uses the 3-axis accelerometer during active capture with a 1.8s debounce cooldown and haptic pulse. The Public Automation Intent API lets Tasker, MacroDroid, Bluetooth buttons, and Android Auto trigger recordings hands-free."
            )
        }
        Spacer(modifier = Modifier.height(8.dp))

        val preRollSec = appConfig.resolvedPreRollDurationSec()
        val ramMb = PreRollRingBuffer.estimatedMegabytes(
            AudioCodecProfile.AAC_M4A.defaultSampleRateHz,
            preRollSec
        )
        Text(
            text = "PRE-ROLL DASHCAM RAM BUFFER (${String.format(Locale.US, "%.1f", ramMb)} MB RAM · 0 DISK WEAR)",
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.sp,
            color = tokens.accentSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PreRollRingBuffer.PRESET_SECONDS.forEach { sec ->
                val selected = preRollSec == sec
                AimMatrixChip(
                    label = "${sec}s",
                    selected = selected,
                    accentColor = tokens.accentSecondary,
                    onClick = { onConfigChanged(appConfig.copy(preRollDurationSec = sec)) }
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        SettingSwitchRow(
            title = "Shake-to-Mark Bookmarks",
            subtitle = "Deliberate shake mid-call or mid-memo drops a timestamped bookmark + haptic pulse",
            checked = appConfig.shakeToMarkEnabled,
            onCheckedChange = { onConfigChanged(appConfig.copy(shakeToMarkEnabled = it)) }
        )

        if (appConfig.shakeToMarkEnabled) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "SHAKE SENSITIVITY (1.8s DEBOUNCE)",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                color = tokens.textMuted
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShakeSensitivity.entries.forEach { level ->
                    val selected = appConfig.resolvedShakeSensitivity() == level
                    AimMatrixChip(
                        label = level.label,
                        selected = selected,
                        onClick = { onConfigChanged(appConfig.copy(shakeSensitivity = level.key)) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        SettingSwitchRow(
            title = "Public Automation Intent API",
            subtitle = "Opt-in Tasker, MacroDroid, Bluetooth-button & Android Auto broadcast triggers",
            checked = appConfig.automationApiEnabled,
            onCheckedChange = { onConfigChanged(appConfig.copy(automationApiEnabled = it)) }
        )
        if (appConfig.automationApiEnabled) {
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = appConfig.automationApiToken,
                onValueChange = { onConfigChanged(appConfig.copy(automationApiToken = it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                label = { Text("Optional Shared Token (--es token ...)") }
            )
        }
        SettingSwitchRow(
            title = "Wear OS Companion Bridge (Galaxy / Pixel Watch)",
            subtitle = "100% FOSS Bluetooth RFCOMM sync for offline wrist memos & live call wrist remote",
            checked = appConfig.wearCompanionBridgeEnabled,
            onCheckedChange = { enabled ->
                if (enabled) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        !WearCompanionBridgeService.hasBluetoothConnectPermission(context)
                    ) {
                        bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    } else {
                        onConfigChanged(appConfig.copy(wearCompanionBridgeEnabled = true))
                        WearCompanionBridgeService.start(context)
                    }
                } else {
                    onConfigChanged(appConfig.copy(wearCompanionBridgeEnabled = false))
                    WearCompanionBridgeService.stop(context)
                }
            }
        )
    }

    AimGlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AimSectionLabel(text = "Field Evidence & External Mic")
            AimInfoBubble(
                title = "Opt-In Geotagging & External Mics",
                body = "Geotagging captures a single one-shot GPS coordinate + address tag strictly at recording start (zero background GPS tracking when idle, zero Google Play Services).\n\nExternal USB-C (Rode/DJI/Lavalier) and Bluetooth HFP mics apply to Field Voice Memos; cellular calls remain on the handset path on non-root Android."
            )
        }
        Spacer(modifier = Modifier.height(8.dp))

        SettingSwitchRow(
            title = "Opt-In GPS Geotagging (Schema v2.1)",
            subtitle = "One-shot lat/lon + street label in .props JSON at recording start (zero idle tracking)",
            checked = appConfig.optInGeotagging,
            onCheckedChange = { enabled ->
                if (enabled && !OneShotLocationResolver.hasLocationPermission(context)) {
                    locationPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION
                        )
                    )
                } else {
                    onConfigChanged(appConfig.copy(optInGeotagging = enabled))
                }
            }
        )

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "FIELD MEMO MICROPHONE INPUT",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                color = tokens.textMuted
            )
            Text(
                text = "RESCAN",
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                color = tokens.accentSecondary,
                modifier = Modifier.clickable {
                    detectedMics = AudioInputRouter.listInputDevices(context)
                }
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            InputDevicePreference.entries.forEach { pref ->
                val selected = appConfig.resolvedInputDevicePreference() == pref
                AimMatrixChip(
                    label = pref.label,
                    selected = selected,
                    onClick = { onConfigChanged(appConfig.copy(inputDevicePreference = pref.key)) }
                )
            }
        }
        if (detectedMics.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Detected: ${detectedMics.joinToString(" · ") { it.label }}",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                color = tokens.textMuted
            )
        }
    }

    AimGlassCard {
        AimSectionLabel(text = "Audio Codec & Open Storage")
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                AudioCodecProfile.AAC_M4A to "AAC-LC 48k (Default)",
                AudioCodecProfile.OPUS_OGG to if (OpusOggEncoder.isSupportedOnDevice()) "Opus 24k (.ogg)" else "Opus (API 29+)",
                AudioCodecProfile.FLAC_LOSSLESS to "FLAC Lossless (.flac)"
            ).forEach { (profile, label) ->
                val selected = appConfig.resolvedCodec() == profile
                AimMatrixChip(
                    label = label,
                    selected = selected,
                    accentColor = if (profile == AudioCodecProfile.AAC_M4A) tokens.accent else tokens.accentSecondary,
                    onClick = { onConfigChanged(appConfig.copy(codecId = profile.id)) }
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        val activeCodec = appConfig.resolvedCodec()
        Text(
            text = "${activeCodec.displayLabel} · ${activeCodec.defaultBitrateBps / 1000} kbps · ${activeCodec.defaultSampleRateHz / 1000} kHz mono",
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.sp,
            color = tokens.accent
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Canonical path: /storage/emulated/0/${SidecarStorageContract.CANONICAL_RELATIVE_DIR} (+ .props JSON v2.1 sidecars & .props/media/*.jpg photos auto-synced by aim-mobile-backup).",
            fontFamily = InterFontFamily,
            fontSize = 12.sp,
            color = tokens.textSecondary
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DspSettingsTab(
    appConfig: RecorderAppConfig,
    onConfigChanged: (RecorderAppConfig) -> Unit
) {
    val tokens = LocalAimTokens.current
    AimGlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AimSectionLabel(text = "Real-Time Whisper-First DSP")
            AimInfoBubble(
                title = "Why 3-Stage Pure-Kotlin DSP?",
                body = "1) 80 Hz Butterworth High-Pass Filter removes pocket/wind rumble.\n2) Noise-Gated Adaptive AGC (+6..+20 dB) boosts quiet far-end earpiece audio without amplifying room silence.\n3) Smooth tanh Soft-Clip Limiter keeps loud near-end speech distortion-free for accurate Whisper transcription."
            )
        }
        Spacer(modifier = Modifier.height(8.dp))

        SettingSwitchRow(
            title = "80 Hz High-Pass Filter",
            subtitle = "2nd-order Butterworth HPF cuts low-frequency wind & handling noise",
            checked = appConfig.enableHighPass,
            onCheckedChange = { onConfigChanged(appConfig.copy(enableHighPass = it)) }
        )
        SettingSwitchRow(
            title = "Adaptive Mastering & AGC",
            subtitle = "4-stage K-weighted LUFS + Spectral Tilt + Wiener Denoise on calls · Studio AGC on memos",
            checked = appConfig.enableAgc,
            onCheckedChange = { onConfigChanged(appConfig.copy(enableAgc = it)) }
        )

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "CELLULAR / VOIP 4-STAGE MASTERING (MAX +${appConfig.callAgcMaxGainDb} dB · K-LUFS + WIENER DENOISE)",
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.sp,
            color = tokens.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Slider(
            value = appConfig.callAgcMaxGainDb.toFloat(),
            onValueChange = { value ->
                onConfigChanged(appConfig.copy(callAgcMaxGainDb = value.roundToInt().coerceIn(14, 50)))
            },
            valueRange = 14f..50f,
            steps = 35,
            enabled = appConfig.enableAgc,
            colors = SliderDefaults.colors(
                thumbColor = tokens.accent,
                activeTrackColor = tokens.accent
            )
        )

        Text(
            text = "FIELD VOICE MEMO AGC (+${appConfig.agcMaxGainDb} dB · CRISP STUDIO PROFILE)",
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.sp,
            color = tokens.textMuted
        )
        Slider(
            value = appConfig.agcMaxGainDb.toFloat(),
            onValueChange = { value ->
                onConfigChanged(appConfig.copy(agcMaxGainDb = value.roundToInt().coerceIn(6, 20)))
            },
            valueRange = 6f..20f,
            steps = 13,
            enabled = appConfig.enableAgc,
            colors = SliderDefaults.colors(
                thumbColor = tokens.accentSecondary,
                activeTrackColor = tokens.accentSecondary
            )
        )
        SettingSwitchRow(
            title = "Soft-Clip Limiter (tanh)",
            subtitle = "Linear below 0.85; smooth compression below 0.98 ceiling",
            checked = appConfig.enableLimiter,
            onCheckedChange = { onConfigChanged(appConfig.copy(enableLimiter = it)) }
        )
    }

    AimGlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AimSectionLabel(text = "Silence Skipping (VAD Auto-Pause)")
            AimInfoBubble(
                title = "Pre-Speech Lead-In & Hangover VAD",
                body = "Trims sustained dead air during long Field Voice Memos, lectures, and job-site walkthroughs. Keeps a 100 ms pre-speech lead-in buffer and 600 ms trailing hangover so hard consonant onsets and word endings are never clipped."
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        SettingSwitchRow(
            title = "Skip Dead Air in Field Memos",
            subtitle = "Automatically pauses encoding during silence while preserving speech onsets",
            checked = appConfig.silenceSkipEnabled,
            onCheckedChange = { onConfigChanged(appConfig.copy(silenceSkipEnabled = it)) }
        )
        if (appConfig.silenceSkipEnabled) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "SILENCE THRESHOLD (${appConfig.silenceThresholdDb} dBFS · 600 ms HANGOVER)",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                color = tokens.accentSecondary
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SilenceSkipVadConfig.THRESHOLD_PRESETS_DB.forEach { db ->
                    val selected = appConfig.silenceThresholdDb == db
                    AimMatrixChip(
                        label = "$db dBFS",
                        selected = selected,
                        accentColor = tokens.accentSecondary,
                        onClick = { onConfigChanged(appConfig.copy(silenceThresholdDb = db)) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VaultAndRulesSettingsTab(
    storagePath: String,
    appConfig: RecorderAppConfig,
    onConfigChanged: (RecorderAppConfig) -> Unit
) {
    val tokens = LocalAimTokens.current
    val scope = rememberCoroutineScope()
    val telemetry by RecordingStateBus.state.collectAsStateWithLifecycle()
    var allowDraft by remember(appConfig.allowlistNumbers) {
        mutableStateOf(appConfig.allowlistNumbers.joinToString(", "))
    }
    var blockDraft by remember(appConfig.blocklistNumbers) {
        mutableStateOf(appConfig.blocklistNumbers.joinToString(", "))
    }
    var verifyingChain by remember { mutableStateOf(false) }
    var chainReport by remember { mutableStateOf<ChainVerificationReport?>(null) }
    var testingSync by remember { mutableStateOf(false) }

    AimGlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AimSectionLabel(text = "Zero-Trust Privacy Vault")
            AimInfoBubble(
                title = "Local Biometric & Private Vault",
                body = "App Biometric Lock gates launch behind local Android BiometricPrompt / screen lock (zero Play Services). Per-recording Private Vault tags hide sensitive items in Feed until unlocked and suppress external sync broadcasts unless explicitly opted in."
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        SettingSwitchRow(
            title = "Require Biometric / PIN to Open App",
            subtitle = "Zero Play Services local Android BiometricPrompt gate",
            checked = appConfig.appBiometricLockEnabled,
            onCheckedChange = { onConfigChanged(appConfig.copy(appBiometricLockEnabled = it)) }
        )
        SettingSwitchRow(
            title = "Allow External Sync of Vault Recordings",
            subtitle = "Keep OFF so Private Vault recordings remain strictly on-device",
            checked = appConfig.syncVaultRecordings,
            onCheckedChange = { onConfigChanged(appConfig.copy(syncVaultRecordings = it)) }
        )
    }

    AimGlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AimSectionLabel(text = "Cryptographic Provenance Chain")
            AimInfoBubble(
                title = "Tamper-Evident SHA-256 Hash Chain",
                body = "Each recording's audio SHA-256, UTC timestamp, duration, and sequence number are cryptographically linked to the previous recording's chain hash inside .props JSON. Tap Verify to audit every audio file on disk against its chain seal."
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        SettingSwitchRow(
            title = "Seal New Recordings in Hash Chain",
            subtitle = "Writes prev_sha256 + chain_hash provenance seals into .props JSON",
            checked = appConfig.provenanceChainEnabled,
            onCheckedChange = { onConfigChanged(appConfig.copy(provenanceChainEnabled = it)) }
        )
        Spacer(modifier = Modifier.height(8.dp))
        AimMatrixButton(
            text = if (verifyingChain) "Verifying Chain..." else "Verify Provenance Chain",
            enabled = !verifyingChain,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                verifyingChain = true
                scope.launch {
                    val report = withContext(Dispatchers.IO) {
                        ProvenanceChainLedger.verifyStorage(
                            storageManager = RecordingStorageManager(File(storagePath)),
                            verifyAudioFileBytes = true
                        )
                    }
                    chainReport = report
                    verifyingChain = false
                }
            }
        )
        chainReport?.let { rep ->
            Spacer(modifier = Modifier.height(8.dp))
            val statusText = if (rep.isIntact) {
                if (rep.deletedCount > 0) {
                    "INTACT · ${rep.validCount}/${rep.sealedCount} verified · ${rep.deletedCount} deleted"
                } else {
                    "INTACT · ${rep.validCount}/${rep.sealedCount} sealed verified (${rep.unsealedCount} pre-v0.6)"
                }
            } else {
                "ALERT · ${rep.tamperedAudioFiles.size} tampered audio · ${rep.brokenChainLinks.size} broken links"
            }
            AimMonospacePill(
                text = statusText,
                accentColor = if (rep.isIntact) tokens.statusOnline else tokens.statusError
            )
        }
    }

    AimGlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AimSectionLabel(text = "Standalone Cloud Sync (Optional)")
            AimInfoBubble(
                title = "Zero-Lock-In WebDAV / S3 + AES-256-GCM",
                body = "Optional direct export for standalone users running aim-recorder without aim-mobile-backup. Supports WebDAV (Nextcloud/Synology) and S3-Compatible (Cloudflare R2, MinIO, Backblaze B2, AWS) with optional client-side AES-256-GCM encryption (.aimenc)."
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SyncDestinationType.entries.forEach { dest ->
                AimMatrixChip(
                    label = dest.label,
                    selected = appConfig.resolvedStandaloneSyncType() == dest,
                    onClick = { onConfigChanged(appConfig.copy(standaloneSyncType = dest.key)) }
                )
            }
        }

        val syncType = appConfig.resolvedStandaloneSyncType()
        if (syncType != SyncDestinationType.NONE) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = appConfig.standaloneSyncUrl,
                onValueChange = { onConfigChanged(appConfig.copy(standaloneSyncUrl = it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = {
                    Text(if (syncType == SyncDestinationType.WEBDAV) "WebDAV Base URL (https://...)" else "S3 Endpoint URL (https://...)")
                }
            )
            if (syncType == SyncDestinationType.S3_COMPATIBLE) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = appConfig.standaloneSyncBucket,
                        onValueChange = { onConfigChanged(appConfig.copy(standaloneSyncBucket = it)) },
                        modifier = Modifier.weight(1.3f),
                        singleLine = true,
                        label = { Text("Bucket") }
                    )
                    OutlinedTextField(
                        value = appConfig.standaloneSyncRegion,
                        onValueChange = { onConfigChanged(appConfig.copy(standaloneSyncRegion = it)) },
                        modifier = Modifier.weight(0.9f),
                        singleLine = true,
                        label = { Text("Region") }
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = appConfig.standaloneSyncUsername,
                onValueChange = { onConfigChanged(appConfig.copy(standaloneSyncUsername = it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = {
                    Text(if (syncType == SyncDestinationType.WEBDAV) "Username" else "Access Key ID")
                }
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = appConfig.standaloneSyncSecret,
                onValueChange = { onConfigChanged(appConfig.copy(standaloneSyncSecret = it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                label = {
                    Text(if (syncType == SyncDestinationType.WEBDAV) "Password / App Token" else "Secret Access Key")
                }
            )
            Spacer(modifier = Modifier.height(6.dp))
            SettingSwitchRow(
                title = "Client-Side AES-256-GCM Encryption (.aimenc)",
                subtitle = "Encrypts audio & sidecars locally before upload (PBKDF2 120k)",
                checked = appConfig.standaloneSyncEncryptEnabled,
                onCheckedChange = { onConfigChanged(appConfig.copy(standaloneSyncEncryptEnabled = it)) }
            )
            if (appConfig.standaloneSyncEncryptEnabled) {
                OutlinedTextField(
                    value = appConfig.standaloneSyncPassphrase,
                    onValueChange = { onConfigChanged(appConfig.copy(standaloneSyncPassphrase = it)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text("Zero-Trust Encryption Passphrase") }
                )
                if (appConfig.standaloneSyncPassphrase.isBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Fail-closed guard active: uploads stay blocked until a passphrase is set.",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = tokens.statusWarning
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            AimMatrixButton(
                text = if (testingSync || telemetry.isStandaloneSyncRunning) {
                    "Testing Sync Endpoint..."
                } else {
                    "Test Cloud Sync Connection"
                },
                enabled = !testingSync && !telemetry.isStandaloneSyncRunning,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    testingSync = true
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            StandaloneSyncCoordinator.testConnection(appConfig, publishTelemetry = true)
                        }
                        testingSync = false
                    }
                }
            )
            val syncErr = telemetry.lastStandaloneSyncError
            val syncOk = telemetry.lastStandaloneSyncSummary
            if (!syncErr.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = syncErr,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = tokens.statusError
                )
            } else if (!syncOk.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = syncOk,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = tokens.statusOnline
                )
            }
        }
    }

    AimGlassCard {
        AimSectionLabel(text = "Caller Filter Mode")
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                RuleFilterMode.RECORD_ALL to "Record All",
                RuleFilterMode.ALLOWLIST_ONLY to "Allowlist Only",
                RuleFilterMode.BLOCKLIST_EXCLUDE to "Blocklist Exclude"
            ).forEach { (mode, label) ->
                val selected = appConfig.filterMode.equals(mode.name, ignoreCase = true)
                AimMatrixChip(
                    label = label,
                    selected = selected,
                    onClick = { onConfigChanged(appConfig.copy(filterMode = mode.name)) }
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        SettingSwitchRow(
            title = "Record Unknown / Private Numbers",
            subtitle = "Keep enabled if carrier hides caller ID during ringing",
            checked = appConfig.recordUnknownNumbers,
            onCheckedChange = { onConfigChanged(appConfig.copy(recordUnknownNumbers = it)) }
        )

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = allowDraft,
            onValueChange = { raw ->
                allowDraft = raw
                val parsed = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                onConfigChanged(appConfig.copy(allowlistNumbers = parsed))
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Allowlist Numbers (CSV)") },
            singleLine = true
        )

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = blockDraft,
            onValueChange = { raw ->
                blockDraft = raw
                val parsed = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                onConfigChanged(appConfig.copy(blocklistNumbers = parsed))
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Blocklist Numbers (CSV)") },
            singleLine = true
        )

        Spacer(modifier = Modifier.height(12.dp))
        AimMonospacePill(
            text = "ZERO SILENT AUTO-DELETE ENFORCED",
            accentColor = tokens.statusOnline
        )
    }
}

@Composable
private fun GuideAndThemeTab(
    appConfig: RecorderAppConfig,
    onConfigChanged: (RecorderAppConfig) -> Unit
) {
    val context = LocalContext.current

    val openUrl: (String) -> Unit = { url ->
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    AimSovereignHeroCard(
        badgeText = "100% OPEN SOURCE · ZERO PAYWALLS",
        subtitle = "Zero ads. Zero trackers. Single-APK Whisper-first call, VoIP, and field memo capture.",
        triggerKey = appConfig.uiTheme
    )

    AimGlassCard {
        AimSectionLabel(text = "Color Theme (6 Canonical A.I.M. Palettes)")
        Spacer(modifier = Modifier.height(10.dp))
        AimThemeSwatchGrid(
            selectedTheme = AimUiTheme.fromKey(appConfig.uiTheme),
            onSelect = { theme -> onConfigChanged(appConfig.copy(uiTheme = theme.key)) }
        )
    }

    AimCoffeeSupportCard(
        appTitleAndVersion = "A.I.M. RECORDER · v1.1.1 · Apache-2.0",
        description = "Built in the open for sovereign personal infrastructure. Free forever with zero subscriptions — buy Brian a coffee to fuel the A.I.M. Ecosystem.",
        onOpenCoffee = { openUrl("https://buymeacoffee.com/brianv1981") },
        onOpenGithub = { openUrl("https://github.com/BrianV1981/aim-recorder") },
        onOpenEcosystem = { openUrl("https://github.com/BrianV1981/aim-ecosystem") }
    )

    AimGlassCard {
        AimSectionLabel(text = "Sovereign User Guide")
        Spacer(modifier = Modifier.height(10.dp))

        GuideBlock(
            title = "1. Quick Start (Single-APK, Zero Ads)",
            body = "Open the Calibrate tab and confirm all 4 green badges (Mic & Phone, All Files, Accessibility, Battery Unrestricted). The clipboard ADB one-liner safely appends A.I.M. Accessibility without overwriting existing services."
        )
        GuideBlock(
            title = "2. 4-Stage Broadcast Call Mastering & Bluetooth Reality",
            body = "Cellular and VoIP calls spool clean linear 80 Hz HPF PCM-16 live, then run post-hangup ITU-R BS.1770 K-weighted bilateral turn leveling (-19.5 LUFS), dynamic 1.65 kHz spectral-tilt EQ, and 512-pt Wiener denoising before encoding. Two-way Bluetooth SCO capture remains restricted on non-root Android 10-15; use handset earpiece or speakerphone."
        )
        GuideBlock(
            title = "3. Pre-Roll Dashcam, Shake-to-Mark & Non-Destructive Studio Editor",
            body = "Arm the Pre-Roll Dashcam (30s/60s/180s) in RAM with zero disk wear, shake mid-call for eyes-free haptic bookmarks, or trim, cut, and splice clips non-destructively in Studio (saving derived files with remapped bookmarks and derived_from_sha256 lineage)."
        )
        GuideBlock(
            title = "4. Field Evidence, VAD, External Mics & Multi-Codec",
            body = "Opt into one-shot GPS geotagging (Schema v2.1) and snap timestamped job-site evidence photos in Studio or Feed (.props/media/*.jpg). Enable Silence Skipping VAD in DSP, route USB-C/Bluetooth mics for Field Memos, and choose AAC-LC 48k (default), Opus 24k (.ogg), or lossless FLAC (.flac)."
        )
        GuideBlock(
            title = "5. Zero-Trust Privacy Vault, Provenance Tombstones & Network Scope",
            body = "Biometric App & Vault locks auto-re-lock on backgrounding, and manual Feed deletes write signed tombstones so Verify Provenance Chain stays intact. INTERNET permission is strictly dormant unless you opt into standalone WebDAV/S3 sync (with fail-closed AES-256-GCM) or one-shot reverse Geocoder — zero telemetry, zero ads, zero Play Services."
        )
    }
}

@Composable
private fun GuideBlock(title: String, body: String) {
    val tokens = LocalAimTokens.current
    Column(modifier = Modifier.padding(bottom = 10.dp)) {
        Text(
            text = title,
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            color = tokens.textPrimary
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = body,
            fontFamily = InterFontFamily,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = tokens.textSecondary
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = LocalAimTokens.current
    val pulseGlobal = LocalMatrixScramblePulse.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                color = tokens.textPrimary
            )
            Text(
                text = subtitle,
                fontFamily = InterFontFamily,
                fontSize = 11.sp,
                color = tokens.textMuted
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = {
                pulseGlobal()
                onCheckedChange(it)
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = tokens.accentFg,
                checkedTrackColor = tokens.accent
            )
        )
    }
}
