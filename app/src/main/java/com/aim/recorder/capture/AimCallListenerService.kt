package com.aim.recorder.capture

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * Minimal native AccessibilityService living directly inside com.aim.recorder (Single-APK Invariant).
 *
 * Strictly uses TYPE_WINDOW_STATE_CHANGED with canRetrieveWindowContent="false" solely to:
 * 1. Retain concurrent microphone capture eligibility during active calls on non-root Android 10-15.
 * 2. Keep TelephonyCallMonitor armed for automatic cellular call capture.
 * 3. Identify foreground VoIP call packages (WhatsApp/Signal/Teams/Zoom/Telegram/Meet).
 *
 * Never reads screen text, UI hierarchies, notifications, or passwords.
 */
class AimCallListenerService : AccessibilityService() {

    private var telephonyMonitor: TelephonyCallMonitor? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "AimCallListenerService connected")
        RecordingStateBus.setAccessibilityConnected(true)

        val monitor = TelephonyCallMonitor(applicationContext)
        telephonyMonitor = monitor
        monitor.start()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg in RecordingRulesConfig.DEFAULT_VOIP_PACKAGES) {
            RecordingStateBus.setActiveVoipPackage(pkg)
        } else if (RecordingStateBus.state.value.activeVoipPackage != null && pkg != packageName) {
            RecordingStateBus.setActiveVoipPackage(null)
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
        telephonyMonitor?.stop()
        telephonyMonitor = null
        RecordingStateBus.setAccessibilityConnected(false)
        RecordingStateBus.setActiveVoipPackage(null)
    }

    companion object {
        private const val TAG = "AimCallListenerService"
        const val COMPONENT_FLATTENED = "com.aim.recorder/.capture.AimCallListenerService"
        const val ADB_ENABLE_COMMAND =
            "adb shell settings put secure enabled_accessibility_services $COMPONENT_FLATTENED"

        fun isEnabledInSystemSettings(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val expectedShort = COMPONENT_FLATTENED
            val expectedFull = ComponentName(context, AimCallListenerService::class.java).flattenToString()
            return enabled.split(':').any { token ->
                token.equals(expectedShort, ignoreCase = true) ||
                    token.equals(expectedFull, ignoreCase = true)
            }
        }
    }
}
