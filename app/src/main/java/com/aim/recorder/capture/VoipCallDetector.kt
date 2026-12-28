package com.aim.recorder.capture

import java.util.Locale

sealed interface VoipTransitionAction {
    data object None : VoipTransitionAction
    data class StartVoipRecording(
        val voipPackage: String,
        val appDisplayName: String
    ) : VoipTransitionAction

    data object StopVoipRecording : VoipTransitionAction
}

/**
 * Pure-JVM VoIP call state detector combining foreground VoIP package windows
 * (from AimCallListenerService) with Android AudioManager MODE_IN_COMMUNICATION state.
 */
class VoipCallDetector {
    private var lastForegroundVoipPackage: String? = null
    private var activeVoipPackage: String? = null

    fun onForegroundPackageChanged(
        packageName: String?,
        allowedPackages: Set<String> = RecordingRulesConfig.DEFAULT_VOIP_PACKAGES
    ) {
        val normalized = packageName?.trim()?.lowercase(Locale.US).orEmpty()
        val allowedLower = allowedPackages.map { it.trim().lowercase(Locale.US) }.toSet()
        if (normalized.isNotEmpty() && normalized in allowedLower) {
            lastForegroundVoipPackage = normalized
        }
    }

    fun onCommunicationAudioModeChanged(
        inCommunicationMode: Boolean,
        cellularCallActive: Boolean,
        allowedPackages: Set<String> = RecordingRulesConfig.DEFAULT_VOIP_PACKAGES
    ): VoipTransitionAction {
        if (cellularCallActive) {
            return VoipTransitionAction.None
        }

        val allowedLower = allowedPackages.map { it.trim().lowercase(Locale.US) }.toSet()
        if (inCommunicationMode) {
            if (activeVoipPackage != null) {
                return VoipTransitionAction.None
            }
            val candidate = lastForegroundVoipPackage
            if (candidate != null && candidate in allowedLower) {
                activeVoipPackage = candidate
                return VoipTransitionAction.StartVoipRecording(
                    voipPackage = candidate,
                    appDisplayName = displayNameForPackage(candidate)
                )
            }
            return VoipTransitionAction.None
        } else {
            val wasActive = activeVoipPackage != null
            activeVoipPackage = null
            return if (wasActive) {
                VoipTransitionAction.StopVoipRecording
            } else {
                VoipTransitionAction.None
            }
        }
    }

    fun isVoipCallActive(): Boolean = activeVoipPackage != null

    fun reset() {
        lastForegroundVoipPackage = null
        activeVoipPackage = null
    }

    companion object {
        fun displayNameForPackage(packageName: String): String = when (packageName.lowercase(Locale.US)) {
            "com.whatsapp" -> "WhatsApp"
            "org.thoughtcrime.securesms" -> "Signal"
            "com.microsoft.teams" -> "Teams"
            "us.zoom.videomeetings" -> "Zoom"
            "org.telegram.messenger" -> "Telegram"
            "com.google.android.apps.tachyon",
            "com.google.android.apps.meetings" -> "Meet"
            else -> packageName.substringAfterLast('.').replaceFirstChar { it.uppercase(Locale.US) }
        }
    }
}
