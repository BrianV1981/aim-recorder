package com.aim.recorder.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class AudioDspPipelineTest {

    private fun sinePcm16(
        rmsDb: Double,
        freqHz: Double,
        sampleRateHz: Int = 32_000,
        sampleCount: Int = 3_200,
        dcOffset: Double = 0.0
    ): ShortArray {
        val peak = 10.0.pow(rmsDb / 20.0) * sqrt(2.0)
        return ShortArray(sampleCount) { n ->
            val v = (dcOffset + peak * sin(2.0 * PI * freqHz * n / sampleRateHz)).coerceIn(-1.0, 1.0)
            (v * 32767.0).roundToInt().toShort()
        }
    }

    @Test
    fun fullChainRemovesDcRumbleAndBoostsQuietSpeech() {
        val pipeline = AudioDspPipeline(
            DspConfig(
                sampleRateHz = 32_000,
                enableHighPass = true,
                highPassCutoffHz = 80.0,
                enableAgc = true,
                agcTargetRmsDb = -16f,
                agcMaxGainDb = 16f,
                enableLimiter = true
            )
        )

        // Feed 1.2 seconds of quiet 800 Hz speech riding on a large 0.35 DC offset.
        var lastMetrics: DspFrameMetrics? = null
        var lastFrame = ShortArray(0)
        for (chunk in 0 until 12) {
            val frame = sinePcm16(rmsDb = -32.0, freqHz = 800.0, sampleCount = 3_200, dcOffset = 0.35)
            lastMetrics = pipeline.processPcm16InPlace(frame)
            lastFrame = frame
        }

        val metrics = lastMetrics!!
        val meanOut = lastFrame.map { it.toDouble() / 32768.0 }.average()
        assertTrue("DC offset should be removed (< 0.01), was $meanOut", abs(meanOut) < 0.01)
        assertTrue("AGC should lift quiet voice > 10 dB, was ${metrics.appliedAgcGainDb}", metrics.appliedAgcGainDb > 10f)
        assertTrue("Output RMS should rise toward -16 dBFS, was ${metrics.outputRmsDb}", metrics.outputRmsDb > -22f)
        assertTrue("Waveform normalized level should be > 0.5, was ${metrics.normalizedLevel}", metrics.normalizedLevel > 0.5f)
    }

    @Test
    fun softLimiterPreventsHardClippingOnLoudTransients() {
        val pipeline = AudioDspPipeline(
            DspConfig(
                sampleRateHz = 32_000,
                enableHighPass = false,
                enableAgc = false,
                enableLimiter = true,
                limiterThreshold = 0.85f,
                limiterCeiling = 0.98f
            )
        )

        val loudFrame = ShortArray(640) { i -> if (i % 2 == 0) Short.MAX_VALUE else (-32767).toShort() }
        val (processed, metrics) = pipeline.processPcm16(loudFrame)

        assertTrue("Expected limiter to engage on full-scale spikes", metrics.limitedSamples == 640)
        val maxSample = processed.maxOf { abs(it.toInt()) }
        val ceilingInt16 = (0.98f * 32767f).roundToInt() + 1
        assertTrue("Max output sample $maxSample must stay <= $ceilingInt16", maxSample <= ceilingInt16)
    }

    @Test
    fun bypassModePreservesSamplesAndMeasuresAccurateRmsDb() {
        val pipeline = AudioDspPipeline(
            DspConfig(
                enableHighPass = false,
                enableAgc = false,
                enableLimiter = false
            )
        )

        // Silence metering
        val silence = ShortArray(320)
        val (_, silenceMetrics) = pipeline.processPcm16(silence)
        assertEquals(AudioDspPipeline.SILENCE_FLOOR_DB, silenceMetrics.outputRmsDb, 0.01f)
        assertEquals(0f, silenceMetrics.normalizedLevel, 0.001f)

        // Full-scale sine RMS is -3.01 dBFS
        val fullScaleSine = sinePcm16(rmsDb = -3.01, freqHz = 1_000.0, sampleCount = 3_200)
        val (bypassed, sineMetrics) = pipeline.processPcm16(fullScaleSine)

        assertEquals(-3.01f, sineMetrics.inputRmsDb, 0.15f)
        assertEquals(-3.01f, sineMetrics.outputRmsDb, 0.15f)
        assertEquals(0f, sineMetrics.appliedAgcGainDb, 0.001f)
        assertEquals(0, sineMetrics.limitedSamples)
        for (i in fullScaleSine.indices) {
            assertTrue(abs(fullScaleSine[i].toInt() - bypassed[i].toInt()) <= 1)
        }
    }
}
