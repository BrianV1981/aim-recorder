package com.aim.recorder.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SilenceSkipVadProcessorTest {

    private val sampleRate = 16_000
    private val frameSamples = 320 // 20 ms

    private fun silenceFrame(): ShortArray = ShortArray(frameSamples) { 2 }

    private fun speechFrame(phaseOffset: Int = 0): ShortArray = ShortArray(frameSamples) { i ->
        (sin(2.0 * PI * 440.0 * (i + phaseOffset) / sampleRate) * 8_000.0).toInt().toShort()
    }

    @Test
    fun skipsSustainedSilenceAndPreservesOnsetLeadInAndHangoverTail() {
        val vad = SilenceSkipVadProcessor(
            SilenceSkipVadConfig(
                sampleRateHz = sampleRate,
                silenceThresholdDb = -44f,
                hangoverMs = 100L, // 5 frames
                preSpeechLeadInMs = 60L // 3 frames
            )
        )

        // Feed 10 silent frames (200 ms) -> all skipped initially, last 3 kept in lead-in queue.
        repeat(10) {
            val d = vad.processFrame(silenceFrame())
            assertTrue(d.framesToEmit.isEmpty())
            assertTrue(d.isSkippingSilence)
            assertFalse(d.isSpeechActive)
        }
        assertEquals(200L, vad.totalSkippedMs)

        // Speech onset: must flush 3 lead-in frames + 1 speech frame = 4 frames!
        val onset = vad.processFrame(speechFrame(0))
        assertTrue(onset.isSpeechActive)
        assertFalse(onset.isSkippingSilence)
        assertEquals(4, onset.framesToEmit.size)
        // Lead-in (60 ms) reclaimed from skipped total: 200 - 60 = 140 ms skipped.
        assertEquals(140L, vad.totalSkippedMs)

        // 4 more active speech frames -> emitted 1:1.
        repeat(4) { idx ->
            val d = vad.processFrame(speechFrame((idx + 1) * frameSamples))
            assertEquals(1, d.framesToEmit.size)
            assertTrue(d.isSpeechActive)
        }

        // Trailing silence: first 5 frames (100 ms hangover) MUST be preserved!
        repeat(5) { idx ->
            val d = vad.processFrame(silenceFrame())
            assertEquals("Hangover frame $idx must be kept", 1, d.framesToEmit.size)
            assertFalse(d.isSkippingSilence)
        }

        // Subsequent silence frames after hangover expires MUST be skipped.
        repeat(10) {
            val d = vad.processFrame(silenceFrame())
            assertTrue(d.framesToEmit.isEmpty())
            assertTrue(d.isSkippingSilence)
        }
        assertEquals(340L, vad.totalSkippedMs)
        assertEquals(260L, vad.totalKeptMs)
    }

    @Test
    fun resetClearsAccumulatedCountersAndState() {
        val vad = SilenceSkipVadProcessor(SilenceSkipVadConfig(sampleRateHz = sampleRate))
        repeat(5) { vad.processFrame(silenceFrame()) }
        assertEquals(100L, vad.totalSkippedMs)

        vad.reset()
        assertEquals(0L, vad.totalSkippedMs)
        assertEquals(0L, vad.totalKeptMs)
    }
}
