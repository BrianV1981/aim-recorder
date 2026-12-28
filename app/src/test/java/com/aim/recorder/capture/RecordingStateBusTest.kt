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
}
