package com.aim.recorder.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class BiquadHighPassFilterTest {

    private fun measureSteadyStateGainDb(
        filter: BiquadHighPassFilter,
        freqHz: Double,
        sampleRateHz: Int = 32_000,
        totalSeconds: Double = 0.5
    ): Double {
        filter.reset()
        val totalSamples = (sampleRateHz * totalSeconds).toInt()
        val settleSamples = totalSamples / 2
        var inSumSq = 0.0
        var outSumSq = 0.0

        for (n in 0 until totalSamples) {
            val x = (0.5 * sin(2.0 * PI * freqHz * n / sampleRateHz)).toFloat()
            val y = filter.processSample(x)
            if (n >= settleSamples) {
                inSumSq += x.toDouble() * x.toDouble()
                outSumSq += y.toDouble() * y.toDouble()
            }
        }
        val ratio = sqrt(outSumSq / inSumSq).coerceAtLeast(1e-9)
        return 20.0 * log10(ratio)
    }

    @Test
    fun rejectsDcOffsetToNearZero() {
        val hpf = BiquadHighPassFilter(sampleRateHz = 32_000, cutoffHz = 80.0)
        var lastOutput = 1.0f
        for (i in 0 until 16_000) {
            lastOutput = hpf.processSample(0.6f)
        }
        assertTrue("Expected DC output < 1e-4, was $lastOutput", kotlin.math.abs(lastOutput) < 1e-4f)
    }

    @Test
    fun stronglyAttenuatesSubBassRumble() {
        val hpf = BiquadHighPassFilter(sampleRateHz = 32_000, cutoffHz = 80.0)
        val gain20Hz = measureSteadyStateGainDb(hpf, freqHz = 20.0)
        // 2nd-order Butterworth drops at 12 dB/octave -> 2 octaves below 80 Hz is ~ -24 dB.
        assertTrue("Expected 20 Hz attenuation < -22 dB, was $gain20Hz dB", gain20Hz < -22.0)
    }

    @Test
    fun hitsMinus3dBCornerAtCutoffFrequency() {
        val hpf = BiquadHighPassFilter(sampleRateHz = 32_000, cutoffHz = 80.0)
        val gain80Hz = measureSteadyStateGainDb(hpf, freqHz = 80.0, totalSeconds = 1.0)
        assertEquals(-3.01, gain80Hz, 0.35)
    }

    @Test
    fun preservesVoicePassbandFrequenciesAtUnity() {
        val hpf = BiquadHighPassFilter(sampleRateHz = 32_000, cutoffHz = 80.0)
        val gain300Hz = measureSteadyStateGainDb(hpf, freqHz = 300.0)
        val gain1000Hz = measureSteadyStateGainDb(hpf, freqHz = 1_000.0)
        val gain3000Hz = measureSteadyStateGainDb(hpf, freqHz = 3_000.0)

        assertTrue("300 Hz passband should be >= -0.25 dB, was $gain300Hz", gain300Hz > -0.25 && gain300Hz < 0.15)
        assertEquals(0.0, gain1000Hz, 0.1)
        assertEquals(0.0, gain3000Hz, 0.1)
    }

    @Test
    fun handlesNonFiniteInputSafelyAndResetsDeterministically() {
        val hpf = BiquadHighPassFilter(sampleRateHz = 32_000, cutoffHz = 80.0)
        val safeNaN = hpf.processSample(Float.NaN)
        val safeInf = hpf.processSample(Float.POSITIVE_INFINITY)
        assertTrue(safeNaN.isFinite())
        assertTrue(safeInf.isFinite())

        hpf.reset()
        val firstRun = FloatArray(64) { i -> sin(2.0 * PI * 440.0 * i / 32_000.0).toFloat() }
        val secondRun = firstRun.copyOf()
        hpf.processBlock(firstRun)
        hpf.reset()
        hpf.processBlock(secondRun)

        for (i in firstRun.indices) {
            assertEquals(firstRun[i], secondRun[i], 1e-6f)
        }
    }
}
