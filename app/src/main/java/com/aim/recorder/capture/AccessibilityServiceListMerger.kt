package com.aim.recorder.capture

/**
 * Pure-JVM append-safe accessibility component list merger and ADB command builder (REC-007).
 *
 * Ensures enabling A.I.M. Recorder's minimal AimCallListenerService via ADB or helper tooling
 * preserves any existing third-party accessibility services enabled on the user's handset.
 */
object AccessibilityServiceListMerger {

    const val COMPONENT_SHORT = "com.aim.recorder/.capture.AimCallListenerService"
    const val COMPONENT_FULL = "com.aim.recorder/com.aim.recorder.capture.AimCallListenerService"

    /**
     * Cross-shell (POSIX bash/zsh + Windows PowerShell) append-safe ADB one-liner with zero
     * inner double quotes so host shells never mangle Android /system/bin/sh variable expansion.
     */
    const val APPEND_SAFE_ADB_COMMAND =
        "adb shell 's=$COMPONENT_SHORT; f=$COMPONENT_FULL; c=\$(settings get secure enabled_accessibility_services); case :\$c: in *:\$s:*|*:\$f:*) ;; :null:|::) settings put secure enabled_accessibility_services \$s ;; *) settings put secure enabled_accessibility_services \$c:\$s ;; esac; settings put secure accessibility_enabled 1'"

    fun isComponentPresent(
        enabledRaw: String?,
        expectedShort: String = COMPONENT_SHORT,
        expectedFull: String = COMPONENT_FULL
    ): Boolean {
        val raw = enabledRaw?.trim() ?: return false
        if (raw.isEmpty() || raw.equals("null", ignoreCase = true)) return false
        return raw.split(':').any { token ->
            val trimmed = token.trim()
            trimmed.equals(expectedShort, ignoreCase = true) ||
                trimmed.equals(expectedFull, ignoreCase = true)
        }
    }

    fun mergeComponentPreservingExisting(
        existingRaw: String?,
        componentShort: String = COMPONENT_SHORT,
        componentFull: String = COMPONENT_FULL
    ): String {
        val existingTokens = existingRaw
            ?.split(':')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            .orEmpty()

        val alreadyPresent = existingTokens.any { token ->
            token.equals(componentShort, ignoreCase = true) ||
                token.equals(componentFull, ignoreCase = true)
        }
        val finalTokens = if (alreadyPresent) {
            existingTokens
        } else {
            existingTokens + componentShort
        }
        return finalTokens.joinToString(":")
    }
}
