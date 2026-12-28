package com.aim.recorder.capture

import com.aim.recorder.storage.AudioCodecProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class RecordingStateBusTest {

    @Before
    fun setUp() {
        RecordingStateBus.resetForTest()
    }

    @Test
    fun tracksRecordingPauseBookmarksAndWaveformRingBuffer() {
        assertNull(RecordingStateBus.addLiveBookmark("Ignored while idle"))

        RecordingStateBus.onRecordingStarted(
            sourceType = RecordingSourceType.CELLULAR,
            direction = CallDirection.INCOMING,
            peerLabel = "Jane Doe",
            audioSourceActive = "VOICE_RECOGNITION",
            codec = AudioCodecProfile.AAC_M4A
        )

        assertEquals(CaptureStatus.RECORDING, RecordingStateBus.state.value.status)

        // Feed more telemetry ticks than the ring buffer capacity to verify capping.
        for (i in 1..40) {
            RecordingStateBus.onFrameTelemetry(
                elapsedMs = i * 100L,
                inputRmsDb = -30f,
                outputRmsDb = -16f,
                appliedAgcGainDb = 14f,
                normalizedLevel = 0.7f
            )
        }
        assertEquals(RecordingTelemetryState.WAVEFORM_BAR_COUNT, RecordingStateBus.state.value.waveformBars.size)
        assertEquals(4_000L, RecordingStateBus.state.value.elapsedMs)

        val mark = RecordingStateBus.addLiveBookmark("Quote agreed", nowEpochMs = 1798470079000L)
        assertNotNull(mark)
        assertEquals(4_000L, mark!!.offsetMs)
        assertEquals("Quote agreed", mark.label)

        RecordingStateBus.onPausedChanged(true)
        assertEquals(CaptureStatus.PAUSED, RecordingStateBus.state.value.status)

        RecordingStateBus.onPausedChanged(false)
        assertEquals(CaptureStatus.RECORDING, RecordingStateBus.state.value.status)

        RecordingStateBus.onRecordingStopped(summary = "Saved test.m4a")
        assertEquals(CaptureStatus.IDLE, RecordingStateBus.state.value.status)
        assertEquals("Saved test.m4a", RecordingStateBus.state.value.lastCompletedSummary)
        assertEquals(0, RecordingStateBus.state.value.bookmarks.size)
    }

    @Test
    fun tracksPreRollArmedTelemetryAndPromotionIntoLiveRecording() {
        RecordingStateBus.onPreRollArmed(
            capacityMs = 60_000L,
            audioSourceActive = "VOICE_RECOGNITION"
        )
        assertEquals(CaptureStatus.PRE_ROLL_ARMED, RecordingStateBus.state.value.status)
        assertEquals(60_000L, RecordingStateBus.state.value.preRollCapacityMs)
        // Bookmarks are ignored while only buffering in RAM (not yet promoted).
        assertNull(RecordingStateBus.addLiveBookmark("Too early"))

        RecordingStateBus.onPreRollTelemetry(
            bufferedMs = 42_500L,
            capacityMs = 60_000L,
            inputRmsDb = -28f,
            normalizedLevel = 0.55f
        )
        assertEquals(42_500L, RecordingStateBus.state.value.preRollBufferedMs)

        val triggerMark = com.aim.recorder.storage.RecordingBookmark(
            offsetMs = 42_500L,
            label = "Pre-Roll Trigger",
            createdAtIso = "2026-12-28T14:30:00Z"
        )
        RecordingStateBus.onPreRollPromotedToRecording(
            sourceType = RecordingSourceType.VOICE_MEMO,
            direction = CallDirection.UNKNOWN,
            peerLabel = "Pre-Roll Memo",
            audioSourceActive = "VOICE_RECOGNITION",
            codec = AudioCodecProfile.AAC_M4A,
            initialElapsedMs = 42_500L,
            triggerBookmark = triggerMark
        )
        assertEquals(CaptureStatus.RECORDING, RecordingStateBus.state.value.status)
        assertEquals(42_500L, RecordingStateBus.state.value.elapsedMs)
        assertEquals(0L, RecordingStateBus.state.value.preRollBufferedMs)
        assertEquals(1, RecordingStateBus.state.value.bookmarks.size)
        assertEquals("Pre-Roll Trigger", RecordingStateBus.state.value.bookmarks.first().label)
    }
}
