package com.aim.recorder.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingRulesEngineTest {

    @Test
    fun defaultConfigEnforcesZeroSilentAutoDeleteInvariant() {
        val config = RecordingRulesConfig()
        assertNull("Auto-delete must default to disabled (null)", config.autoDeleteRetentionDays)
    }

    @Test
    fun voiceMemosAlwaysBypassCallFiltersAndMinDuration() {
        val engine = RecordingRulesEngine(
            RecordingRulesConfig(
                recordCellular = false,
                recordVoip = false,
                filterMode = RuleFilterMode.ALLOWLIST_ONLY,
                allowlistNumbers = emptySet(),
                minDurationMs = 10_000L
            )
        )

        val startDecision = engine.evaluateCallStart(
            CallSessionCandidate(sourceType = RecordingSourceType.VOICE_MEMO)
        )
        assertTrue(startDecision.shouldRecord)
        assertEquals(DecisionReason.ALLOWED_VOICE_MEMO, startDecision.reason)

        val shortMemo = engine.evaluatePostRecording(durationMs = 1_200L, sourceType = RecordingSourceType.VOICE_MEMO)
        assertTrue(shortMemo.shouldKeep)
        assertEquals(PostRecordingReason.KEPT, shortMemo.reason)
    }

    @Test
    fun allowlistAndBlocklistNormalizeUsPhoneFormats() {
        val allowEngine = RecordingRulesEngine(
            RecordingRulesConfig(
                filterMode = RuleFilterMode.ALLOWLIST_ONLY,
                allowlistNumbers = setOf("+1 (727) 641-1296")
            )
        )

        val matchingLocal = allowEngine.evaluateCallStart(
            CallSessionCandidate(
                sourceType = RecordingSourceType.CELLULAR,
                direction = CallDirection.INCOMING,
                phoneNumber = "727-641-1296"
            )
        )
        assertTrue(matchingLocal.shouldRecord)
        assertEquals(DecisionReason.ALLOWED_BY_ALLOWLIST, matchingLocal.reason)

        val nonMatching = allowEngine.evaluateCallStart(
            CallSessionCandidate(
                sourceType = RecordingSourceType.CELLULAR,
                phoneNumber = "+18135550199"
            )
        )
        assertFalse(nonMatching.shouldRecord)
        assertEquals(DecisionReason.BLOCKED_NOT_IN_ALLOWLIST, nonMatching.reason)

        val blockEngine = RecordingRulesEngine(
            RecordingRulesConfig(
                filterMode = RuleFilterMode.BLOCKLIST_EXCLUDE,
                blocklistNumbers = setOf("7276411296")
            )
        )
        val blocked = blockEngine.evaluateCallStart(
            CallSessionCandidate(
                sourceType = RecordingSourceType.CELLULAR,
                phoneNumber = "1-727-641-1296"
            )
        )
        assertFalse(blocked.shouldRecord)
        assertEquals(DecisionReason.BLOCKED_IN_BLOCKLIST, blocked.reason)
    }

    @Test
    fun enforcesCellularAndVoipTogglesAndAllowedPackages() {
        val engine = RecordingRulesEngine(
            RecordingRulesConfig(
                recordCellular = false,
                recordVoip = true,
                allowedVoipPackages = setOf("com.whatsapp", "org.thoughtcrime.securesms")
            )
        )

        val cellular = engine.evaluateCallStart(
            CallSessionCandidate(sourceType = RecordingSourceType.CELLULAR, phoneNumber = "7275550100")
        )
        assertFalse(cellular.shouldRecord)
        assertEquals(DecisionReason.BLOCKED_CELLULAR_DISABLED, cellular.reason)

        val whatsApp = engine.evaluateCallStart(
            CallSessionCandidate(
                sourceType = RecordingSourceType.VOIP,
                voipPackage = "com.whatsapp",
                contactName = "Jane Doe"
            )
        )
        assertTrue(whatsApp.shouldRecord)

        val unconfiguredApp = engine.evaluateCallStart(
            CallSessionCandidate(
                sourceType = RecordingSourceType.VOIP,
                voipPackage = "com.example.randomdialer",
                contactName = "Jane Doe"
            )
        )
        assertFalse(unconfiguredApp.shouldRecord)
        assertEquals(DecisionReason.BLOCKED_VOIP_APP_NOT_ENABLED, unconfiguredApp.reason)
    }

    @Test
    fun respectsUnknownCallerToggleAndMinDurationDiscard() {
        val engine = RecordingRulesEngine(
            RecordingRulesConfig(
                recordUnknownNumbers = false,
                minDurationMs = 3_000L
            )
        )

        val unknownCall = engine.evaluateCallStart(
            CallSessionCandidate(
                sourceType = RecordingSourceType.CELLULAR,
                phoneNumber = "Private"
            )
        )
        assertFalse(unknownCall.shouldRecord)
        assertEquals(DecisionReason.BLOCKED_UNKNOWN_NUMBER, unknownCall.reason)

        val tooShort = engine.evaluatePostRecording(2_999L, RecordingSourceType.CELLULAR)
        assertFalse(tooShort.shouldKeep)
        assertEquals(PostRecordingReason.DISCARDED_TOO_SHORT, tooShort.reason)

        val zeroDuration = engine.evaluatePostRecording(0L, RecordingSourceType.CELLULAR)
        assertFalse(zeroDuration.shouldKeep)
        assertEquals(PostRecordingReason.DISCARDED_ZERO_DURATION, zeroDuration.reason)

        val validCall = engine.evaluatePostRecording(3_000L, RecordingSourceType.CELLULAR)
        assertTrue(validCall.shouldKeep)
        assertEquals(PostRecordingReason.KEPT, validCall.reason)
    }
}
