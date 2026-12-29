package com.aim.recorder.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.aim.recorder.security.AndroidKeystoreSecretProtector

/**
 * Exported BroadcastReceiver exposing A.I.M. Recorder's Public Automation Intent API
 * for Tasker, MacroDroid, Bluetooth headset button mappers, Flic buttons, volume-key
 * remappers, and Android Auto / Google Assistant voice routines.
 */
class AutomationIntentReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appContext = context.applicationContext
        val config = AndroidKeystoreSecretProtector.openSettingsStore(appContext).load()

        val extrasMap = buildMap<String, String?> {
            put(AutomationIntentContract.EXTRA_LABEL, intent.getStringExtra(AutomationIntentContract.EXTRA_LABEL))
            put(AutomationIntentContract.EXTRA_MEMO_SLUG, intent.getStringExtra(AutomationIntentContract.EXTRA_MEMO_SLUG))
            put(AutomationIntentContract.EXTRA_TITLE, intent.getStringExtra(AutomationIntentContract.EXTRA_TITLE))
            put(AutomationIntentContract.EXTRA_TOKEN, intent.getStringExtra(AutomationIntentContract.EXTRA_TOKEN))
            val durationInt = intent.getIntExtra(AutomationIntentContract.EXTRA_DURATION_SEC, -1)
            val durationExtra = if (durationInt > 0) {
                durationInt.toString()
            } else {
                intent.getStringExtra(AutomationIntentContract.EXTRA_DURATION_SEC)
            }
            put(AutomationIntentContract.EXTRA_DURATION_SEC, durationExtra)
        }

        val command = AutomationIntentContract.parse(
            action = action,
            extras = extrasMap,
            automationApiEnabled = config.automationApiEnabled,
            requiredToken = config.automationApiToken
        )

        when (command) {
            is AutomationCommand.StartMemo -> {
                Log.i(TAG, "Automation intent -> START_MEMO (slug=${command.memoSlug})")
                RecordingForegroundService.startRecording(
                    context = appContext,
                    sourceType = RecordingSourceType.VOICE_MEMO,
                    memoSlug = command.memoSlug ?: "automation_memo"
                )
            }

            AutomationCommand.Stop -> {
                Log.i(TAG, "Automation intent -> STOP")
                RecordingForegroundService.stopRecording(appContext)
            }

            is AutomationCommand.AddBookmark -> {
                Log.i(TAG, "Automation intent -> ADD_BOOKMARK (label=${command.label})")
                RecordingForegroundService.addBookmark(
                    context = appContext,
                    label = command.label,
                    triggerHaptic = true
                )
            }

            is AutomationCommand.SavePreRoll -> {
                Log.i(TAG, "Automation intent -> SAVE_PREROLL (slug=${command.memoSlug})")
                RecordingForegroundService.savePreRoll(
                    context = appContext,
                    memoSlug = command.memoSlug,
                    triggerLabel = command.triggerLabel
                )
            }

            is AutomationCommand.ArmPreRoll -> {
                val duration = command.durationSeconds ?: config.resolvedPreRollDurationSec()
                Log.i(TAG, "Automation intent -> ARM_PREROLL (${duration}s)")
                RecordingForegroundService.armPreRoll(
                    context = appContext,
                    durationSeconds = duration
                )
            }

            is AutomationCommand.Ignored -> {
                Log.w(TAG, "Ignored automation intent '$action': ${command.reason}")
            }
        }
    }

    companion object {
        private const val TAG = "AutomationIntentRx"
    }
}
