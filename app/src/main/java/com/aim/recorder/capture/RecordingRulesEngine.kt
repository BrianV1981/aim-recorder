package com.aim.recorder.capture

import java.util.Locale

enum class RecordingSourceType(val wireValue: String) {
    CELLULAR("cellular"),
    VOIP("voip"),
    VOICE_MEMO("memo")
}

enum class CallDirection(val wireValue: String) {
    INCOMING("incoming"),
    OUTGOING("outgoing"),
    UNKNOWN("unknown")
}

enum class RuleFilterMode {
    RECORD_ALL,
    ALLOWLIST_ONLY,
    BLOCKLIST_EXCLUDE
}

enum class DecisionReason {
    ALLOWED_VOICE_MEMO,
    ALLOWED_ALL_CALLS,
    ALLOWED_BY_ALLOWLIST,
    ALLOWED_NOT_BLOCKED,
    BLOCKED_CELLULAR_DISABLED,
    BLOCKED_VOIP_DISABLED,
    BLOCKED_VOIP_APP_NOT_ENABLED,
    BLOCKED_UNKNOWN_NUMBER,
    BLOCKED_NOT_IN_ALLOWLIST,
    BLOCKED_IN_BLOCKLIST
}

enum class PostRecordingReason {
    KEPT,
    DISCARDED_TOO_SHORT,
    DISCARDED_ZERO_DURATION
}

data class RecordingRulesConfig(
    val recordCellular: Boolean = true,
    val recordVoip: Boolean = true,
    val allowedVoipPackages: Set<String> = DEFAULT_VOIP_PACKAGES,
    val filterMode: RuleFilterMode = RuleFilterMode.RECORD_ALL,
    val allowlistNumbers: Set<String> = emptySet(),
    val blocklistNumbers: Set<String> = emptySet(),
    val recordUnknownNumbers: Boolean = true,
    val minDurationMs: Long = 3_000L,
    /**
     * Null enforces the Zero Silent Destructive Deletes invariant: recordings are never
     * auto-deleted unless explicitly configured by the Operator.
     */
    val autoDeleteRetentionDays: Int? = null
) {
    init {
        require(minDurationMs >= 0L) { "minDurationMs must be >= 0, was $minDurationMs" }
        require(autoDeleteRetentionDays == null || autoDeleteRetentionDays > 0) {
            "autoDeleteRetentionDays must be null or > 0, was $autoDeleteRetentionDays"
        }
    }

    companion object {
        val DEFAULT_VOIP_PACKAGES: Set<String> = setOf(
            "com.whatsapp",
            "org.thoughtcrime.securesms",
            "com.microsoft.teams",
            "us.zoom.videomeetings",
            "org.telegram.messenger",
            "com.google.android.apps.tachyon",
            "com.google.android.apps.meetings"
        )
    }
}

data class CallSessionCandidate(
    val sourceType: RecordingSourceType,
    val direction: CallDirection = CallDirection.UNKNOWN,
    val phoneNumber: String? = null,
    val contactName: String? = null,
    val voipPackage: String? = null
)

data class RecordingDecision(
    val shouldRecord: Boolean,
    val reason: DecisionReason
)

data class PostRecordingDecision(
    val shouldKeep: Boolean,
    val reason: PostRecordingReason
)

/**
 * Pure-JVM rules engine deciding which cellular/VoIP calls to record and whether
 * completed calls satisfy the minimum duration filter.
 */
class RecordingRulesEngine(
    val config: RecordingRulesConfig = RecordingRulesConfig()
) {
    private val normalizedAllowlist: Set<String> = config.allowlistNumbers
        .map { normalizeIdentifier(it) }
        .filter { it.isNotEmpty() }
        .toSet()

    private val normalizedBlocklist: Set<String> = config.blocklistNumbers
        .map { normalizeIdentifier(it) }
        .filter { it.isNotEmpty() }
        .toSet()

    private val normalizedVoipPackages: Set<String> = config.allowedVoipPackages
        .map { it.trim().lowercase(Locale.US) }
        .filter { it.isNotEmpty() }
        .toSet()

    fun evaluateCallStart(candidate: CallSessionCandidate): RecordingDecision {
        // Explicit user-initiated field voice memos always bypass call filtering rules.
        if (candidate.sourceType == RecordingSourceType.VOICE_MEMO) {
            return RecordingDecision(shouldRecord = true, reason = DecisionReason.ALLOWED_VOICE_MEMO)
        }

        if (candidate.sourceType == RecordingSourceType.CELLULAR && !config.recordCellular) {
            return RecordingDecision(shouldRecord = false, reason = DecisionReason.BLOCKED_CELLULAR_DISABLED)
        }

        if (candidate.sourceType == RecordingSourceType.VOIP) {
            if (!config.recordVoip) {
                return RecordingDecision(shouldRecord = false, reason = DecisionReason.BLOCKED_VOIP_DISABLED)
            }
            val pkg = candidate.voipPackage?.trim()?.lowercase(Locale.US).orEmpty()
            if (pkg.isEmpty() || pkg !in normalizedVoipPackages) {
                return RecordingDecision(
                    shouldRecord = false,
                    reason = DecisionReason.BLOCKED_VOIP_APP_NOT_ENABLED
                )
            }
        }

        val normalizedKey = normalizeIdentifier(candidate.phoneNumber ?: candidate.contactName)
        if (normalizedKey.isEmpty() && !config.recordUnknownNumbers) {
            return RecordingDecision(shouldRecord = false, reason = DecisionReason.BLOCKED_UNKNOWN_NUMBER)
        }

        return when (config.filterMode) {
            RuleFilterMode.RECORD_ALL -> {
                RecordingDecision(shouldRecord = true, reason = DecisionReason.ALLOWED_ALL_CALLS)
            }

            RuleFilterMode.ALLOWLIST_ONLY -> {
                if (normalizedKey.isNotEmpty() && normalizedKey in normalizedAllowlist) {
                    RecordingDecision(shouldRecord = true, reason = DecisionReason.ALLOWED_BY_ALLOWLIST)
                } else {
                    RecordingDecision(shouldRecord = false, reason = DecisionReason.BLOCKED_NOT_IN_ALLOWLIST)
                }
            }

            RuleFilterMode.BLOCKLIST_EXCLUDE -> {
                if (normalizedKey.isNotEmpty() && normalizedKey in normalizedBlocklist) {
                    RecordingDecision(shouldRecord = false, reason = DecisionReason.BLOCKED_IN_BLOCKLIST)
                } else {
                    RecordingDecision(shouldRecord = true, reason = DecisionReason.ALLOWED_NOT_BLOCKED)
                }
            }
        }
    }

    fun evaluatePostRecording(
        durationMs: Long,
        sourceType: RecordingSourceType
    ): PostRecordingDecision {
        if (durationMs <= 0L) {
            return PostRecordingDecision(
                shouldKeep = false,
                reason = PostRecordingReason.DISCARDED_ZERO_DURATION
            )
        }
        if (sourceType == RecordingSourceType.VOICE_MEMO) {
            return PostRecordingDecision(shouldKeep = true, reason = PostRecordingReason.KEPT)
        }
        if (durationMs < config.minDurationMs) {
            return PostRecordingDecision(
                shouldKeep = false,
                reason = PostRecordingReason.DISCARDED_TOO_SHORT
            )
        }
        return PostRecordingDecision(shouldKeep = true, reason = PostRecordingReason.KEPT)
    }

    companion object {
        /**
         * Normalizes phone numbers so +1 (727) 641-1296, 17276411296, and 727-641-1296
         * resolve to the same canonical key. Falls back to lowercased handle for VoIP IDs.
         */
        fun normalizeIdentifier(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return ""

            val digits = buildString(trimmed.length) {
                for (ch in trimmed) {
                    if (ch in '0'..'9') append(ch)
                }
            }

            if (digits.length >= 7) {
                return if (digits.length == 11 && digits.startsWith("1")) {
                    digits.substring(1)
                } else {
                    digits
                }
            }

            val handle = trimmed.lowercase(Locale.US)
            return if (handle == "unknown" || handle == "private" || handle == "anonymous") {
                ""
            } else {
                handle
            }
        }
    }
}
