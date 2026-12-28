package com.aim.recorder

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aim.recorder.calibration.AudioSourceCandidate
import com.aim.recorder.capture.AimCallListenerService
import com.aim.recorder.capture.CaptureStatus
import com.aim.recorder.capture.RecordingForegroundService
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.capture.RecordingStateBus
import com.aim.recorder.storage.AudioCodecProfile
import com.aim.recorder.storage.RecordedEntry
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.storage.RecordingSettingsStore
import com.aim.recorder.storage.RecordingStorageManager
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
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settingsStore = remember {
                RecordingSettingsStore(File(filesDir, RecordingSettingsStore.CONFIG_FILE_NAME))
            }
            var appConfig by remember { mutableStateOf(settingsStore.load()) }
            val currentTheme = AimUiTheme.fromKey(appConfig.uiTheme)

            AimRecorderTheme(aimTheme = currentTheme) {
                AimRecorderControlDeck(
                    appConfig = appConfig,
                    onConfigChanged = { updated ->
                        appConfig = updated
                        settingsStore.save(updated)
                    }
                )
            }
        }
    }
}

private data class DeviceReadinessSnapshot(
    val hasMicPermission: Boolean,
    val hasPhoneStatePermission: Boolean,
    val hasNotificationsPermission: Boolean,
    val hasAllFilesAccess: Boolean,
    val isBatteryUnrestricted: Boolean,
    val isAccessibilityEnabledInSettings: Boolean,
    val storagePathLabel: String,
    val isCanonicalPublicStorage: Boolean
)

private fun inspectReadiness(context: Context): DeviceReadinessSnapshot {
    val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    val hasPhone = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
        PackageManager.PERMISSION_GRANTED
    val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
    val hasAllFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        true
    }
    val pm = context.getSystemService(PowerManager::class.java)
    val batteryOk = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    val accessibilityEnabled = AimCallListenerService.isEnabledInSystemSettings(context)
    val appExt = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
    val loc = RecordingStorageManager.resolveActiveDirectory(
        externalStorageRoot = Environment.getExternalStorageDirectory(),
        hasAllFilesAccess = hasAllFiles,
        appExternalFilesDir = appExt
    )

    return DeviceReadinessSnapshot(
        hasMicPermission = hasMic,
        hasPhoneStatePermission = hasPhone,
        hasNotificationsPermission = hasNotif,
        hasAllFilesAccess = hasAllFiles,
        isBatteryUnrestricted = batteryOk,
        isAccessibilityEnabledInSettings = accessibilityEnabled,
        storagePathLabel = loc.directory.absolutePath,
        isCanonicalPublicStorage = loc.isCanonicalPublic
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AimRecorderControlDeck(
    appConfig: RecorderAppConfig,
    onConfigChanged: (RecorderAppConfig) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val tokens = LocalAimTokens.current
    val telemetry by RecordingStateBus.state.collectAsStateWithLifecycle()

    var refreshTick by remember { mutableIntStateOf(0) }
    var readiness by remember { mutableStateOf(inspectReadiness(context)) }
    var recordings by remember { mutableStateOf<List<RecordedEntry>>(emptyList()) }
    var adbCopied by remember { mutableStateOf(false) }

    var playingPath by remember { mutableStateOf<String?>(null) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    val stopPlayback = {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        playingPath = null
    }

    DisposableEffect(Unit) {
        onDispose { stopPlayback() }
    }

    val refreshAll = {
        readiness = inspectReadiness(context)
        val mgr = RecordingStorageManager(File(readiness.storagePathLabel))
        recordings = mgr.listRecordings(limit = 20)
    }

    LaunchedEffect(refreshTick, telemetry.status, telemetry.lastCompletedSummary) {
        refreshAll()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val runtimePermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshTick++
    }

    val requiredRuntimePermissions = remember {
        buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.READ_PHONE_STATE)
            add(Manifest.permission.READ_CALL_LOG)
            add(Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    val accessibilityLive = telemetry.isAccessibilityServiceConnected || readiness.isAccessibilityEnabledInSettings
    val isActiveCapture = telemetry.status != CaptureStatus.IDLE

    AimMatrixBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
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
                    text = if (isActiveCapture) telemetry.status.name else "v0.2.0 READY",
                    accentColor = if (isActiveCapture) tokens.statusError else tokens.accent,
                    leadingDot = true,
                    pulsing = isActiveCapture || accessibilityLive
                )
            }

            // Status pills
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AimMonospacePill(
                    text = if (accessibilityLive) "ACCESSIBILITY ON" else "ACCESSIBILITY OFF",
                    accentColor = if (accessibilityLive) tokens.statusOnline else tokens.statusWarning,
                    leadingDot = true
                )
                AimMonospacePill(
                    text = if (telemetry.isTelephonyMonitorArmed) "CALL HOOK ARMED" else "CALL HOOK IDLE",
                    accentColor = if (telemetry.isTelephonyMonitorArmed) tokens.statusOnline else tokens.textMuted
                )
                AimMonospacePill(
                    text = if (readiness.isCanonicalPublicStorage) "DOCS/AIMRECORDER" else "APP STORAGE",
                    accentColor = if (readiness.isCanonicalPublicStorage) tokens.accentSecondary else tokens.statusWarning
                )
                AimMonospacePill(
                    text = "AAC-LC 48K",
                    accentColor = tokens.accent
                )
            }

            // Live Capture & DSP Studio Card
            AimGlassCard(highlighted = isActiveCapture) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AimSectionLabel(
                        text = if (isActiveCapture) {
                            "LIVE ${telemetry.sourceType?.wireValue ?: "CAPTURE"}"
                        } else {
                            "DSP ENGINE & LIVE CAPTURE"
                        }
                    )
                    AimInfoBubble(
                        title = "Non-Root Bluetooth Limitation",
                        body = "Android 10-15 restricts two-way Bluetooth SCO call recording for non-root apps. " +
                            "Use handset earpiece or speakerphone for clearest far-end capture with Adaptive AGC."
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                LiveWaveformCanvas(
                    levels = telemetry.waveformBars,
                    activeColor = if (telemetry.status == CaptureStatus.PAUSED) tokens.statusWarning else tokens.accent
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatDurationMs(telemetry.elapsedMs),
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "OUT ${formatDb(telemetry.outputRmsDb)} · AGC +${String.format(Locale.US, "%.1f", telemetry.appliedAgcGainDb)} dB",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = tokens.accent
                    )
                }

                if (telemetry.bookmarks.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Bookmarks (${telemetry.bookmarks.size}): " +
                            telemetry.bookmarks.joinToString(" · ") { "${formatDurationMs(it.offsetMs)} ${it.label}" },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = tokens.accentSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                telemetry.lastCompletedSummary?.let { summary ->
                    Spacer(modifier = Modifier.height(6.dp))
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

                Spacer(modifier = Modifier.height(12.dp))
                if (!isActiveCapture) {
                    Button(
                        onClick = {
                            stopPlayback()
                            if (!readiness.hasMicPermission) {
                                runtimePermissionsLauncher.launch(requiredRuntimePermissions)
                            } else {
                                RecordingForegroundService.startRecording(
                                    context = context,
                                    sourceType = RecordingSourceType.VOICE_MEMO,
                                    memoSlug = "field_memo"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accent,
                            contentColor = tokens.accentFg
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Start Field Voice Memo (.m4a 48k)",
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.Bold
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
                            shape = RoundedCornerShape(10.dp)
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

                        OutlinedButton(
                            onClick = { RecordingForegroundService.addBookmark(context) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Outlined.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("+Mark", fontSize = 12.sp)
                        }

                        Button(
                            onClick = { RecordingForegroundService.stopRecording(context) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = tokens.statusError,
                                contentColor = androidx.compose.ui.graphics.Color.White
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Stop", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }

            // Permissions & 1-Command ADB Accessibility Setup Card
            AimGlassCard {
                AimSectionLabel(text = "Single-APK Call Capture Setup")
                Spacer(modifier = Modifier.height(10.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { runtimePermissionsLauncher.launch(requiredRuntimePermissions) },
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
                            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            runCatching { context.startActivity(intent) }
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = if (accessibilityLive) "Accessibility OK" else "Enable Accessibility",
                            fontSize = 12.sp,
                            color = if (accessibilityLive) tokens.statusOnline else tokens.statusWarning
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

            // Recent Recordings Feed
            AimGlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AimSectionLabel(text = "Recordings (${recordings.size})")
                    IconButton(
                        onClick = { refreshTick++ },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Refresh recordings",
                            tint = tokens.accentSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Text(
                    text = readiness.storagePathLabel,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = tokens.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(10.dp))

                if (recordings.isEmpty()) {
                    Text(
                        text = "No recordings yet. Tap Start Field Voice Memo or place a test call.",
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        color = tokens.textMuted
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        recordings.take(8).forEach { entry ->
                            val isPlaying = playingPath == entry.audioFile.absolutePath
                            val meta = entry.metadata
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isPlaying) tokens.cardActive else tokens.input)
                                    .border(
                                        1.dp,
                                        if (isPlaying) tokens.accent else tokens.borderHairline,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.GraphicEq,
                                    contentDescription = null,
                                    tint = if (isPlaying) tokens.accent else tokens.accentSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = meta?.contactName?.takeIf { it.isNotBlank() }
                                            ?: meta?.phoneNumber?.takeIf { it.isNotBlank() }
                                            ?: entry.audioFile.name,
                                        fontFamily = InterFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        color = tokens.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val durationLabel = meta?.let { formatDurationMs(it.durationMs) } ?: "--:--"
                                    val kb = (entry.sizeBytes / 1024L).coerceAtLeast(1L)
                                    val marks = meta?.bookmarks?.size ?: 0
                                    val codecTag = meta?.codec ?: entry.audioFile.extension
                                    Text(
                                        text = "$durationLabel · ${kb} KB · $codecTag · $marks marks",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp,
                                        color = tokens.textMuted
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (isPlaying) {
                                            stopPlayback()
                                        } else {
                                            stopPlayback()
                                            runCatching {
                                                val mp = MediaPlayer().apply {
                                                    setDataSource(entry.audioFile.absolutePath)
                                                    setOnCompletionListener { stopPlayback() }
                                                    prepare()
                                                    start()
                                                }
                                                mediaPlayer = mp
                                                playingPath = entry.audioFile.absolutePath
                                            }
                                        }
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                                        contentDescription = if (isPlaying) "Stop playback" else "Play recording",
                                        tint = tokens.accent
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // DSP & Call Capture Tuning
            AimGlassCard {
                AimSectionLabel(text = "Audio DSP & Rules")
                Spacer(modifier = Modifier.height(10.dp))

                ToggleSettingRow(
                    label = "Auto-Record Cellular Calls",
                    subtitle = "Starts via Accessibility + TelephonyCallback",
                    checked = appConfig.autoRecordCellular,
                    onCheckedChange = { onConfigChanged(appConfig.copy(autoRecordCellular = it)) }
                )
                ToggleSettingRow(
                    label = "80 Hz High-Pass Filter",
                    subtitle = "Removes wind & pocket rumble before Whisper",
                    checked = appConfig.enableHighPass,
                    onCheckedChange = { onConfigChanged(appConfig.copy(enableHighPass = it)) }
                )
                ToggleSettingRow(
                    label = "Adaptive Far-End AGC (+${appConfig.agcMaxGainDb} dB)",
                    subtitle = "Noise-gated 5 ms attack / 250 ms release lift",
                    checked = appConfig.enableAgc,
                    onCheckedChange = { onConfigChanged(appConfig.copy(enableAgc = it)) }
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
                        thumbColor = tokens.accent,
                        activeTrackColor = tokens.accent
                    )
                )

                ToggleSettingRow(
                    label = "Soft-Clip Limiter (tanh)",
                    subtitle = "Prevents near-end voice distortion",
                    checked = appConfig.enableLimiter,
                    onCheckedChange = { onConfigChanged(appConfig.copy(enableLimiter = it)) }
                )

                Spacer(modifier = Modifier.height(6.dp))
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
                        Text(
                            text = candidate.displayName,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = if (selected) tokens.accentFg else tokens.textSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) tokens.accent else tokens.input)
                                .border(1.dp, if (selected) tokens.accent else tokens.borderHairline, RoundedCornerShape(8.dp))
                                .clickable {
                                    onConfigChanged(appConfig.copy(audioSource = candidate.wireName))
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Codec: ${AudioCodecProfile.DEFAULT.displayLabel} · ${AudioCodecProfile.DEFAULT.defaultBitrateBps / 1000} kbps · ${AudioCodecProfile.DEFAULT.defaultSampleRateHz / 1000} kHz",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = tokens.textMuted
                )
            }

            // Emerald Matrix 4-Theme Swatch Picker
            AimGlassCard {
                AimSectionLabel(text = "Emerald Matrix Theme")
                Spacer(modifier = Modifier.height(10.dp))
                AimThemeSwatchGrid(
                    selectedTheme = AimUiTheme.fromKey(appConfig.uiTheme),
                    onSelect = { theme ->
                        onConfigChanged(appConfig.copy(uiTheme = theme.key))
                    }
                )
            }
        }
    }
}

@Composable
private fun ToggleSettingRow(
    label: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = LocalAimTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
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
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = tokens.accentFg,
                checkedTrackColor = tokens.accent
            )
        )
    }
}

private fun formatDurationMs(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

private fun formatDb(db: Float): String {
    return if (db <= -95f) "-inf dB" else String.format(Locale.US, "%.1f dB", db)
}
