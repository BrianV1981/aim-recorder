package com.aim.recorder.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CallLog
import android.provider.ContactsContract
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.aim.recorder.storage.RecordingSettingsStore
import java.io.File

/**
 * Monitors cellular call state transitions using TelephonyCallback (API 31+) with
 * PhoneStateListener fallback (API 24-30), applies RecordingRulesEngine, and
 * dispatches start/stop intents to RecordingForegroundService.
 */
class TelephonyCallMonitor(private val context: Context) {

    private val appContext = context.applicationContext
    private val transitionMachine = CallStateTransitionMachine()
    private val settingsStore = RecordingSettingsStore(
        File(appContext.filesDir, RecordingSettingsStore.CONFIG_FILE_NAME)
    )

    private var telephonyManager: TelephonyManager? = null
    private var modernCallback: Any? = null
    private var legacyListener: Any? = null
    private var started: Boolean = false

    fun start(): Boolean {
        if (started) return true
        if (!hasPermission(Manifest.permission.READ_PHONE_STATE)) {
            Log.w(TAG, "READ_PHONE_STATE not granted; TelephonyCallMonitor waiting")
            RecordingStateBus.setTelephonyMonitorArmed(false)
            return false
        }

        val tm = appContext.getSystemService(TelephonyManager::class.java)
            ?: return false
        telephonyManager = tm

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                registerModernCallback(tm)
            } else {
                registerLegacyListener(tm)
            }
            started = true
            RecordingStateBus.setTelephonyMonitorArmed(true)
            Log.i(TAG, "TelephonyCallMonitor armed (SDK ${Build.VERSION.SDK_INT})")
            true
        } catch (se: SecurityException) {
            Log.w(TAG, "Telephony registration blocked by permission: ${se.message}")
            RecordingStateBus.setTelephonyMonitorArmed(false)
            false
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start TelephonyCallMonitor", t)
            RecordingStateBus.setTelephonyMonitorArmed(false)
            false
        }
    }

    fun stop() {
        if (!started) return
        val tm = telephonyManager
        if (tm != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val cb = modernCallback as? TelephonyCallback
                    if (cb != null) tm.unregisterTelephonyCallback(cb)
                } else {
                    unregisterLegacyListener(tm)
                }
            }
        }
        modernCallback = null
        legacyListener = null
        started = false
        transitionMachine.reset()
        RecordingStateBus.setTelephonyMonitorArmed(false)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun registerModernCallback(tm: TelephonyManager) {
        val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(state: Int) {
                handleCallState(state, incomingNumber = null)
            }
        }
        modernCallback = cb
        tm.registerTelephonyCallback(ContextCompat.getMainExecutor(appContext), cb)
    }

    @Suppress("DEPRECATION")
    private fun registerLegacyListener(tm: TelephonyManager) {
        val listener = object : android.telephony.PhoneStateListener() {
            @Deprecated("Deprecated in Java")
            override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                handleCallState(state, incomingNumber = phoneNumber)
            }
        }
        legacyListener = listener
        tm.listen(listener, android.telephony.PhoneStateListener.LISTEN_CALL_STATE)
    }

    @Suppress("DEPRECATION")
    private fun unregisterLegacyListener(tm: TelephonyManager) {
        val listener = legacyListener as? android.telephony.PhoneStateListener ?: return
        tm.listen(listener, android.telephony.PhoneStateListener.LISTEN_NONE)
    }

    private fun handleCallState(androidState: Int, incomingNumber: String?) {
        val mapped = when (androidState) {
            TelephonyManager.CALL_STATE_RINGING -> TelephonyCallState.RINGING
            TelephonyManager.CALL_STATE_OFFHOOK -> TelephonyCallState.OFFHOOK
            else -> TelephonyCallState.IDLE
        }

        val action = transitionMachine.onCallStateChanged(mapped, incomingNumber)
        when (action) {
            CallTransitionAction.None -> Unit

            is CallTransitionAction.StartCellularRecording -> {
                val resolvedNumber = action.phoneNumber ?: queryMostRecentCallLogNumber()
                val contactName = resolveContactName(resolvedNumber)
                val config = settingsStore.load()
                val rules = RecordingRulesEngine(config.toRulesConfig())
                val decision = rules.evaluateCallStart(
                    CallSessionCandidate(
                        sourceType = RecordingSourceType.CELLULAR,
                        direction = action.direction,
                        phoneNumber = resolvedNumber,
                        contactName = contactName
                    )
                )

                if (decision.shouldRecord) {
                    Log.i(TAG, "Starting cellular recording (${action.direction}, reason=${decision.reason})")
                    RecordingForegroundService.startRecording(
                        context = appContext,
                        sourceType = RecordingSourceType.CELLULAR,
                        direction = action.direction,
                        phoneNumber = resolvedNumber,
                        contactName = contactName
                    )
                } else {
                    Log.i(TAG, "Skipping cellular call per rules (${decision.reason})")
                }
            }

            CallTransitionAction.StopCellularRecording -> {
                Log.i(TAG, "Call ended -> stopping cellular recording")
                RecordingForegroundService.stopRecording(appContext)
            }
        }
    }

    private fun resolveContactName(phoneNumber: String?): String? {
        if (phoneNumber.isNullOrBlank() || !hasPermission(Manifest.permission.READ_CONTACTS)) {
            return null
        }
        return runCatching {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber)
            )
            appContext.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun queryMostRecentCallLogNumber(): String? {
        if (!hasPermission(Manifest.permission.READ_CALL_LOG)) return null
        return runCatching {
            val cutoffMs = System.currentTimeMillis() - 60_000L
            appContext.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE),
                "${CallLog.Calls.DATE} >= ?",
                arrayOf(cutoffMs.toString()),
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        private const val TAG = "TelephonyCallMonitor"
    }
}
