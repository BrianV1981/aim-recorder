package com.aim.recorder.capture

import com.aim.recorder.dsp.PreRollRingBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

sealed interface AutomationCommand {
    data class StartMemo(val memoSlug: String?) : AutomationCommand
    data object Stop : AutomationCommand
    data class AddBookmark(val label: String?) : AutomationCommand
    data class SavePreRoll(val memoSlug: String?, val triggerLabel: String?) : AutomationCommand
    data class ArmPreRoll(val durationSeconds: Int?) : AutomationCommand
    data class Ignored(val reason: String) : AutomationCommand
}

/**
 * Pure-JVM public Automation Intent API contract for Tasker, MacroDroid, Bluetooth buttons,
 * Flic triggers, volume-key mappers, and Android Auto / Google Assistant routines.
 *
 * Hardened in v1.1.1 (REC-006): disabled by default (opt-in) with optional constant-time
 * shared token verification (`--es token <secret>`).
 */
object AutomationIntentContract {
    const val ACTION_START_MEMO = "com.aim.recorder.intent.START_MEMO"
    const val ACTION_STOP = "com.aim.recorder.intent.STOP"
    const val ACTION_ADD_BOOKMARK = "com.aim.recorder.intent.ADD_BOOKMARK"
    const val ACTION_SAVE_PREROLL = "com.aim.recorder.intent.SAVE_PREROLL"
    const val ACTION_ARM_PREROLL = "com.aim.recorder.intent.ARM_PREROLL"

    const val EXTRA_LABEL = "label"
    const val EXTRA_MEMO_SLUG = "memo_slug"
    const val EXTRA_TITLE = "title"
    const val EXTRA_DURATION_SEC = "duration_sec"
    const val EXTRA_TOKEN = "token"

    private const val MAX_TEXT_LENGTH = 120

    val ALL_PUBLIC_ACTIONS: Set<String> = setOf(
        ACTION_START_MEMO,
        ACTION_STOP,
        ACTION_ADD_BOOKMARK,
        ACTION_SAVE_PREROLL,
        ACTION_ARM_PREROLL
    )

    fun parse(
        action: String?,
        extras: Map<String, String?> = emptyMap(),
        automationApiEnabled: Boolean = false,
        requiredToken: String? = null
    ): AutomationCommand {
        if (!automationApiEnabled) {
            return AutomationCommand.Ignored("automation_api_disabled")
        }
        val expectedToken = requiredToken?.trim().orEmpty()
        if (expectedToken.isNotEmpty()) {
            val suppliedToken = extras[EXTRA_TOKEN]?.trim().orEmpty()
            val expectedBytes = expectedToken.toByteArray(StandardCharsets.UTF_8)
            val suppliedBytes = suppliedToken.toByteArray(StandardCharsets.UTF_8)
            if (!MessageDigest.isEqual(expectedBytes, suppliedBytes)) {
                return AutomationCommand.Ignored("invalid_automation_token")
            }
        }
        if (action.isNullOrBlank()) {
            return AutomationCommand.Ignored("missing_action")
        }

        val label = sanitizeText(extras[EXTRA_LABEL])
        val slug = sanitizeText(extras[EXTRA_MEMO_SLUG]) ?: sanitizeText(extras[EXTRA_TITLE])

        return when (action) {
            ACTION_START_MEMO -> AutomationCommand.StartMemo(
                memoSlug = slug ?: label
            )

            ACTION_STOP -> AutomationCommand.Stop

            ACTION_ADD_BOOKMARK -> AutomationCommand.AddBookmark(
                label = label ?: slug
            )

            ACTION_SAVE_PREROLL -> AutomationCommand.SavePreRoll(
                memoSlug = slug,
                triggerLabel = label
            )

            ACTION_ARM_PREROLL -> {
                val parsedDuration = extras[EXTRA_DURATION_SEC]
                    ?.trim()
                    ?.toIntOrNull()
                    ?.let { PreRollRingBuffer.sanitizeDurationSeconds(it) }
                AutomationCommand.ArmPreRoll(durationSeconds = parsedDuration)
            }

            else -> AutomationCommand.Ignored("unknown_action:$action")
        }
    }

    private fun sanitizeText(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return if (trimmed.length > MAX_TEXT_LENGTH) {
            trimmed.substring(0, MAX_TEXT_LENGTH)
        } else {
            trimmed
        }
    }
}
