package com.aim.recorder.capture

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.aim.recorder.security.AndroidKeystoreSecretProtector

/**
 * Minimal native AccessibilityService living directly inside com.aim.recorder (Single-APK Invariant).
 *
 * Strictly uses TYPE_WINDOW_STATE_CHANGED with canRetrieveWindowContent="false" solely to:
 * 1. Retain concurrent microphone capture eligibility during active calls on non-root Android 10-15.
 * 2. Keep TelephonyCallMonitor armed for automatic cellular call capture.
 * 3. Detect VoIP calls (WhatsApp/Signal/Teams/Zoom/Telegram/Meet) via window package + MODE_IN_COMMUNICATION.
 *
 * Never reads screen text, UI hierarchies, notifications, or passwords.
 */
class AimCallListenerService : AccessibilityService() {

    private var telephonyMonitor: TelephonyCallMonitor? = null
    private val voipDetector = VoipCallDetector()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var voipPollingActive: Boolean = false
    private var voipIdleChecksRemaining: Int = 0

    private val voipPollRunnable = object : Runnable {
        override fun run() {
            if (!voipPollingActive) return
            evaluateVoipAudioMode()
            if (voipDetector.isVoipCallActive() || voipIdleChecksRemaining > 0) {
                if (!voipDetector.isVoipCallActive()) {
                    voipIdleChecksRemaining--
                }
                mainHandler.postDelayed(this, VOIP_POLL_INTERVAL_MS)
            } else {
                voipPollingActive = false
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "AimCallListenerService connected")
        RecordingStateBus.setAccessibilityConnected(true)

        val monitor = TelephonyCallMonitor(applicationContext)
        telephonyMonitor = monitor
        monitor.start()

        val appConfig = AndroidKeystoreSecretProtector.openSettingsStore(applicationContext).load()
        WearCompanionBridgeService.ensureStartedIfEnabled(applicationContext, appConfig)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg in RecordingRulesConfig.DEFAULT_VOIP_PACKAGES) {
            RecordingStateBus.setActiveVoipPackage(pkg)
            voipDetector.onForegroundPackageChanged(pkg)
            scheduleVoipCheckWindow()
        } else if (RecordingStateBus.state.value.activeVoipPackage != null && pkg != packageName) {
            RecordingStateBus.setActiveVoipPackage(null)
            evaluateVoipAudioMode()
        }
    }

    private fun scheduleVoipCheckWindow() {
        voipIdleChecksRemaining = VOIP_IDLE_WINDOW_CHECKS
        if (!voipPollingActive) {
            voipPollingActive = true
            mainHandler.post(voipPollRunnable)
        }
    }

    private fun evaluateVoipAudioMode() {
        val am = getSystemService(AudioManager::class.java) ?: return
        val mode = am.mode
        val inCommunication = mode == AudioManager.MODE_IN_COMMUNICATION
        val cellularActive = mode == AudioManager.MODE_IN_CALL

        val settingsStore = AndroidKeystoreSecretProtector.openSettingsStore(applicationContext)
        val rulesConfig = settingsStore.load().toRulesConfig()
        val action = voipDetector.onCommunicationAudioModeChanged(
            inCommunicationMode = inCommunication,
            cellularCallActive = cellularActive,
            allowedPackages = rulesConfig.allowedVoipPackages
        )

        when (action) {
            VoipTransitionAction.None -> Unit

            is VoipTransitionAction.StartVoipRecording -> {
                val currentStatus = RecordingStateBus.state.value.status
                if (currentStatus != CaptureStatus.IDLE && currentStatus != CaptureStatus.PRE_ROLL_ARMED) return
                val decision = RecordingRulesEngine(rulesConfig).evaluateCallStart(
                    CallSessionCandidate(
                        sourceType = RecordingSourceType.VOIP,
                        direction = CallDirection.UNKNOWN,
                        contactName = action.appDisplayName,
                        voipPackage = action.voipPackage
                    )
                )
                if (decision.shouldRecord) {
                    Log.i(TAG, "Starting VoIP recording (${action.appDisplayName})")
                    RecordingForegroundService.startRecording(
                        context = applicationContext,
                        sourceType = RecordingSourceType.VOIP,
                        direction = CallDirection.UNKNOWN,
                        contactName = action.appDisplayName,
                        voipApp = action.appDisplayName
                    )
                }
            }

            VoipTransitionAction.StopVoipRecording -> {
                if (RecordingStateBus.state.value.sourceType == RecordingSourceType.VOIP) {
                    Log.i(TAG, "VoIP call ended -> stopping recording")
                    RecordingForegroundService.stopRecording(applicationContext)
                }
            }
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "AimCallListenerService interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        voipPollingActive = false
        mainHandler.removeCallbacks(voipPollRunnable)
        voipDetector.reset()
        telephonyMonitor?.stop()
        telephonyMonitor = null
        RecordingStateBus.setAccessibilityConnected(false)
        RecordingStateBus.setActiveVoipPackage(null)
    }

    companion object {
        private const val TAG = "AimCallListenerService"
        private const val VOIP_POLL_INTERVAL_MS = 1_200L
        private const val VOIP_IDLE_WINDOW_CHECKS = 20 // ~24s lightweight check window after VoIP app opens
        const val COMPONENT_FLATTENED = AccessibilityServiceListMerger.COMPONENT_SHORT
        const val COMPONENT_FULL = AccessibilityServiceListMerger.COMPONENT_FULL
        const val ADB_ENABLE_COMMAND = AccessibilityServiceListMerger.APPEND_SAFE_ADB_COMMAND

        fun isEnabledInSystemSettings(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val expectedFull = ComponentName(context, AimCallListenerService::class.java).flattenToString()
            return AccessibilityServiceListMerger.isComponentPresent(
                enabledRaw = enabled,
                expectedShort = COMPONENT_FLATTENED,
                expectedFull = expectedFull
            )
        }
    }
}
