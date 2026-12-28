package com.aim.recorder.dsp

import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.storage.RecorderAppConfig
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

    @Test
    fun cellularCallProfileLiftsMinus45DbSpeechToMinus18LufsTargetWithoutHardClipping() {
        val config = RecorderAppConfig()
        val callDsp = config.toDspConfig(RecordingSourceType.CELLULAR, sampleRateHz = 32_000)
        assertEquals(28f, callDsp.agcMaxGainDb, 0.01f)
        assertEquals(-64f, callDsp.agcNoiseGateDb, 0.01f)
        assertEquals(-18f, callDsp.agcTargetRmsDb, 0.01f)

        val pipeline = AudioDspPipeline(callDsp)

        // Simulate raw -45 dBFS Galaxy S23 cellular call speech (matches field A/B -43.4 / -47.3 dB)
        var lastMetrics: DspFrameMetrics? = null
        for (chunk in 0 until 15) {
            val frame = sinePcm16(rmsDb = -45.0, freqHz = 700.0, sampleCount = 3_200)
            lastMetrics = pipeline.processPcm16InPlace(frame)
        }
        val boosted = lastMetrics!!
        assertTrue(
            "Expected cellular output RMS near -18 dBFS (-21..-16 dB), was ${boosted.outputRmsDb} dBFS",
            boosted.outputRmsDb in -21.0f..-16.0f
        )
        assertTrue("Expected AGC gain >= 24 dB, was ${boosted.appliedAgcGainDb} dB", boosted.appliedAgcGainDb >= 24f)

        // Sudden loud near-end voice (-6 dBFS) must be bounded cleanly below -0.9 dBFS ceiling
        val loudNearEnd = sinePcm16(rmsDb = -6.0, freqHz = 500.0, sampleCount = 3_200)
        val (processedNearEnd, _) = pipeline.processPcm16(loudNearEnd)
        val maxAbs = processedNearEnd.maxOf { abs(it.toInt()) }
        val ceilingInt16 = (0.89f * 32767f).roundToInt() + 2
        assertTrue("Near-end transient $maxAbs must stay <= $ceilingInt16", maxAbs <= ceilingInt16)
    }

    @Test
    fun cellularCallProfileGatesSilenceBelowMinus64DbAndPreservesMemoProfile() {
        val config = RecorderAppConfig()
        val memoDsp = config.toDspConfig(RecordingSourceType.VOICE_MEMO, sampleRateHz = 32_000)
        assertEquals(14f, memoDsp.agcMaxGainDb, 0.01f)
        assertEquals(-48f, memoDsp.agcNoiseGateDb, 0.01f)

        val callPipeline = AudioDspPipeline(config.toDspConfig(RecordingSourceType.CELLULAR, sampleRateHz = 32_000))
        var metrics: DspFrameMetrics? = null
        for (chunk in 0 until 10) {
            val floorNoise = sinePcm16(rmsDb = -72.0, freqHz = 400.0, sampleCount = 3_200)
            metrics = callPipeline.processPcm16InPlace(floorNoise)
        }
        assertTrue("Silence below -64 dB must stay ungated (< 1 dB gain), was ${metrics!!.appliedAgcGainDb}", metrics.appliedAgcGainDb < 1f)
    }
}
