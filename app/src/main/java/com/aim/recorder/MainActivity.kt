package com.aim.recorder

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.aim.recorder.capture.AimCallListenerService
import com.aim.recorder.capture.CaptureStatus
import com.aim.recorder.capture.RecordingStateBus
import com.aim.recorder.capture.WearCompanionBridgeService
import com.aim.recorder.security.AndroidKeystoreSecretProtector
import com.aim.recorder.security.BiometricVaultController
import com.aim.recorder.security.VaultFilterPolicy
import com.aim.recorder.storage.RecordedEntry
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.storage.RecordingStorageManager
import com.aim.recorder.ui.components.AimGlassCard
import com.aim.recorder.ui.components.AimMatrixButton
import com.aim.recorder.ui.components.AimMonospacePill
import com.aim.recorder.ui.screens.CalibrationWizardScreen
import com.aim.recorder.ui.screens.HandsetReadinessState
import com.aim.recorder.ui.screens.RecordingsFeedScreen
import com.aim.recorder.ui.screens.SettingsScreen
import com.aim.recorder.ui.screens.VoiceMemoStudioScreen
import com.aim.recorder.ui.theme.AimMatrixBackground
import com.aim.recorder.ui.theme.AimMatrixScramble
import com.aim.recorder.ui.theme.AimRecorderTheme
import com.aim.recorder.ui.theme.AimScrambleText
import com.aim.recorder.ui.theme.AimUiTheme
import com.aim.recorder.ui.theme.InterFontFamily
import com.aim.recorder.ui.theme.JetBrainsMonoFamily
import com.aim.recorder.ui.theme.LocalAimTokens
import com.aim.recorder.ui.theme.LocalMatrixScramblePulse
import com.aim.recorder.ui.theme.LocalMatrixScrambleTick
import com.aim.recorder.ui.widget.AimRecorderWidgetProvider
import java.io.File

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settingsStore = AndroidKeystoreSecretProtector.openSettingsStore(applicationContext)
        val initialConfig = settingsStore.load()
        WearCompanionBridgeService.ensureStartedIfEnabled(applicationContext, initialConfig)
        enableEdgeToEdge()
        setContent {
            var appConfig by remember { mutableStateOf(initialConfig) }
            val currentTheme = AimUiTheme.fromKey(appConfig.uiTheme)

            AimRecorderTheme(aimTheme = currentTheme) {
                AimRecorderAppShell(
                    appConfig = appConfig,
                    onConfigChanged = { updated ->
                        appConfig = updated
                        settingsStore.save(updated)
                        AimRecorderWidgetProvider.requestRefreshAll(applicationContext)
                    }
                )
            }
        }
    }
}

private enum class RecorderTab(val label: String, val icon: ImageVector) {
    FEED("Feed", Icons.Outlined.GraphicEq),
    STUDIO("Studio", Icons.Outlined.Mic),
    CALIBRATE("Calibrate", Icons.Outlined.Tune),
    SETTINGS("Settings", Icons.Outlined.Settings)
}

private fun inspectHandsetReadiness(
    context: Context,
    accessibilityConnected: Boolean
): HandsetReadinessState {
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
    val accessibilityLive = accessibilityConnected || AimCallListenerService.isEnabledInSystemSettings(context)
    val appExt = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
    val loc = RecordingStorageManager.resolveActiveDirectory(
        externalStorageRoot = Environment.getExternalStorageDirectory(),
        hasAllFilesAccess = hasAllFiles,
        appExternalFilesDir = appExt
    )

    return HandsetReadinessState(
        hasMicPermission = hasMic,
        hasPhoneStatePermission = hasPhone,
        hasNotificationsPermission = hasNotif,
        hasAllFilesAccess = hasAllFiles,
        isBatteryUnrestricted = batteryOk,
        isAccessibilityLive = accessibilityLive,
        storagePathLabel = loc.directory.absolutePath,
        isCanonicalPublicStorage = loc.isCanonicalPublic
    )
}

@Composable
private fun AimRecorderAppShell(
    appConfig: RecorderAppConfig,
    onConfigChanged: (RecorderAppConfig) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val tokens = LocalAimTokens.current
    val telemetry by RecordingStateBus.state.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(RecorderTab.FEED) }
    var studioEditTargetPath by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var globalScrambleTick by remember { mutableIntStateOf(0) }
    var tabPressTick by remember { mutableIntStateOf(0) }
    var appUnlocked by remember { mutableStateOf(!appConfig.appBiometricLockEnabled) }
    var vaultUnlocked by remember { mutableStateOf(false) }
    var inFlightExternalFlow by remember { mutableStateOf(false) }
    var lockError by remember { mutableStateOf<String?>(null) }
    var readiness by remember {
        mutableStateOf(inspectHandsetReadiness(context, telemetry.isAccessibilityServiceConnected))
    }
    var recordings by remember { mutableStateOf<List<RecordedEntry>>(emptyList()) }

    val hostActivity = context as? FragmentActivity
    val requestBiometricUnlock: (String, String, () -> Unit) -> Unit = { title, subtitle, onOk ->
        if (hostActivity != null && BiometricVaultController.canAuthenticate(hostActivity)) {
            inFlightExternalFlow = true
            BiometricVaultController.authenticate(
                activity = hostActivity,
                title = title,
                subtitle = subtitle,
                onSuccess = {
                    inFlightExternalFlow = false
                    lockError = null
                    onOk()
                },
                onError = { msg ->
                    inFlightExternalFlow = false
                    lockError = msg
                }
            )
        } else {
            // If handset has no screen lock configured, never trap the user out.
            lockError = null
            onOk()
        }
    }

    LaunchedEffect(appConfig.appBiometricLockEnabled) {
        if (!appConfig.appBiometricLockEnabled) {
            appUnlocked = true
        }
    }

    LaunchedEffect(vaultUnlocked) {
        if (!vaultUnlocked) {
            studioEditTargetPath = null
        }
    }

    LaunchedEffect(appUnlocked, appConfig.appBiometricLockEnabled) {
        if (appConfig.appBiometricLockEnabled && !appUnlocked) {
            requestBiometricUnlock(
                "Unlock A.I.M. Recorder",
                "Authenticate with biometrics or device screen lock",
                { appUnlocked = true }
            )
        }
    }

    LaunchedEffect(
        refreshTick,
        telemetry.status,
        telemetry.isMasteringAudio,
        telemetry.lastCompletedSummary,
        telemetry.isAccessibilityServiceConnected
    ) {
        readiness = inspectHandsetReadiness(context, telemetry.isAccessibilityServiceConnected)
        recordings = RecordingStorageManager(File(readiness.storagePathLabel)).listRecordings(limit = 100)
    }

    DisposableEffect(lifecycleOwner, hostActivity, appConfig.appBiometricLockEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    inFlightExternalFlow = false
                    refreshTick++
                }

                Lifecycle.Event.ON_STOP -> {
                    val changingConfigs = hostActivity?.isChangingConfigurations == true
                    if (VaultFilterPolicy.shouldRelockOnStop(
                            isChangingConfigurations = changingConfigs,
                            hasInFlightExternalFlow = inFlightExternalFlow
                        )
                    ) {
                        vaultUnlocked = false
                        studioEditTargetPath = null
                        if (appConfig.appBiometricLockEnabled) {
                            appUnlocked = false
                        }
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val runtimePermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        inFlightExternalFlow = false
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

    val isCaptureBusy = telemetry.status != CaptureStatus.IDLE
    val studioVisibleRecordings = remember(recordings, vaultUnlocked) {
        VaultFilterPolicy.filterVisibleEntries(recordings, vaultUnlocked)
    }

    CompositionLocalProvider(
        LocalMatrixScramblePulse provides { globalScrambleTick++ },
        LocalMatrixScrambleTick provides globalScrambleTick
    ) {
        AimMatrixBackground {
            if (appConfig.appBiometricLockEnabled && !appUnlocked) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeDrawingPadding()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    AimGlassCard(highlighted = true) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = tokens.accent,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "A.I.M. Privacy Vault Locked",
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "Local biometric or device credential required to access recordings.",
                                fontFamily = InterFontFamily,
                                fontSize = 12.sp,
                                color = tokens.textSecondary
                            )
                            lockError?.let { err ->
                                Text(
                                    text = err,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = tokens.statusError
                                )
                            }
                            AimMatrixButton(
                                text = "Unlock with Biometrics",
                                icon = Icons.Outlined.Lock,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    requestBiometricUnlock(
                                        "Unlock A.I.M. Recorder",
                                        "Authenticate with biometrics or device screen lock",
                                        { appUnlocked = true }
                                    )
                                }
                            )
                        }
                    }
                }
            } else {
                Scaffold(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding(),
                containerColor = Color.Transparent,
                topBar = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            AimScrambleText(
                                text = "A.I.M. Recorder",
                                triggerKey = "${appConfig.uiTheme}:$globalScrambleTick",
                                color = tokens.textPrimary,
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                                maxLines = 1,
                                stepIncrement = AimMatrixScramble.BUTTON_STEP
                            )
                            Text(
                                text = if (readiness.isAccessibilityLive) {
                                    "Call Hook Armed · ${appConfig.resolvedCodec().displayLabel}"
                                } else {
                                    "Enable Accessibility in Calibrate"
                                },
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = if (readiness.isAccessibilityLive) tokens.statusOnline else tokens.statusWarning
                            )
                        }
                        AimMonospacePill(
                            text = when {
                                telemetry.isMasteringAudio -> "MASTERING"
                                telemetry.status == CaptureStatus.IDLE -> "v1.1.0"
                                telemetry.status == CaptureStatus.PRE_ROLL_ARMED -> "PRE-ROLL"
                                else -> telemetry.status.name
                            },
                            accentColor = when {
                                telemetry.isMasteringAudio -> tokens.accentSecondary
                                telemetry.status == CaptureStatus.IDLE -> tokens.accent
                                telemetry.status == CaptureStatus.PRE_ROLL_ARMED -> tokens.accentSecondary
                                else -> tokens.statusError
                            },
                            leadingDot = true,
                            pulsing = isCaptureBusy || telemetry.isMasteringAudio || readiness.isAccessibilityLive
                        )
                    }
                },
                bottomBar = {
                    NavigationBar(
                        containerColor = tokens.panel,
                        modifier = Modifier
                            .background(tokens.panel)
                            .border(1.dp, tokens.borderHairline)
                    ) {
                        RecorderTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    currentTab = tab
                                    tabPressTick++
                                    globalScrambleTick++
                                },
                                icon = {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = tab.label,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                label = {
                                    AimScrambleText(
                                        text = tab.label,
                                        triggerKey = if (selected) tabPressTick else 0,
                                        color = if (selected) tokens.accent else tokens.textMuted,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        scrambleOnTap = false,
                                        scrambleOnMount = false,
                                        stepIncrement = AimMatrixScramble.BUTTON_STEP
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = tokens.accentFg,
                                    selectedTextColor = tokens.accent,
                                    indicatorColor = tokens.accent,
                                    unselectedIconColor = tokens.textMuted,
                                    unselectedTextColor = tokens.textMuted
                                )
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (telemetry.isMasteringAudio) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        ) {
                            AimGlassCard(highlighted = true) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.GraphicEq,
                                        contentDescription = null,
                                        tint = tokens.accentSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = telemetry.masteringStatusLabel
                                            ?: "4-Stage Broadcast Mastering in progress...",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp,
                                        color = tokens.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                    when (currentTab) {
                        RecorderTab.FEED -> RecordingsFeedScreen(
                            storagePath = readiness.storagePathLabel,
                            recordings = recordings,
                            groupByDate = appConfig.groupFeedByDate,
                            vaultUnlocked = vaultUnlocked,
                            onRequestUnlockVault = {
                                requestBiometricUnlock(
                                    "Unlock Private Vault",
                                    "Reveal vault-protected recordings",
                                    { vaultUnlocked = true }
                                )
                            },
                            onLockVault = {
                                vaultUnlocked = false
                                studioEditTargetPath = null
                            },
                            onEditInStudio = { entry ->
                                studioEditTargetPath = entry.audioFile.absolutePath
                                currentTab = RecorderTab.STUDIO
                            },
                            onExternalFlowLaunched = { inFlightExternalFlow = true },
                            onExternalFlowFinished = { inFlightExternalFlow = false },
                            onRefresh = { refreshTick++ }
                        )

                        RecorderTab.STUDIO -> VoiceMemoStudioScreen(
                            telemetry = telemetry,
                            appConfig = appConfig,
                            storagePath = readiness.storagePathLabel,
                            recordings = studioVisibleRecordings,
                            vaultUnlocked = vaultUnlocked,
                            initialEditPath = studioEditTargetPath,
                            onClearInitialEditPath = { studioEditTargetPath = null },
                            onRecordingListChanged = { refreshTick++ },
                            onExternalFlowLaunched = { inFlightExternalFlow = true },
                            onExternalFlowFinished = { inFlightExternalFlow = false },
                            hasMicPermission = readiness.hasMicPermission,
                            onRequestMicPermission = {
                                inFlightExternalFlow = true
                                runtimePermissionsLauncher.launch(requiredRuntimePermissions)
                            }
                        )

                        RecorderTab.CALIBRATE -> CalibrationWizardScreen(
                            readiness = readiness,
                            appConfig = appConfig,
                            isCaptureBusy = isCaptureBusy,
                            onRequestRuntimePermissions = {
                                inFlightExternalFlow = true
                                runtimePermissionsLauncher.launch(requiredRuntimePermissions)
                            },
                            onApplyProfile = onConfigChanged
                        )

                        RecorderTab.SETTINGS -> SettingsScreen(
                            storagePath = readiness.storagePathLabel,
                            appConfig = appConfig,
                            onConfigChanged = onConfigChanged
                        )
                    }
                    }
                }
            }
            }
        }
    }
}
