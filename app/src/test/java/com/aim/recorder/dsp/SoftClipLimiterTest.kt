package com.aim.recorder.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SoftClipLimiterTest {

    @Test
    fun passesSamplesLinearlyBelowThresholdWithZeroDistortion() {
        val limiter = SoftClipLimiter(threshold = 0.85f, ceiling = 0.98f)
        val samples = floatArrayOf(-0.85f, -0.5f, -0.1f, 0f, 0.25f, 0.7f, 0.85f)
        val expected = samples.copyOf()

        val limited = limiter.processBlock(samples)
        assertEquals(0, limited)
        assertEquals(0L, limiter.limitedSampleCount)
        for (i in samples.indices) {
            assertEquals(expected[i], samples[i], 1e-7f)
        }
    }

    @Test
    fun strictlyBoundsExtremeOverdriveWithinCeilingAndPreservesSymmetry() {
        val limiter = SoftClipLimiter(threshold = 0.85f, ceiling = 0.98f)
        val testInputs = floatArrayOf(0.9f, 1.0f, 1.5f, 3.0f, 10.0f, 100.0f)

        var previous = 0.85f
        for (x in testInputs) {
            val pos = limiter.processSample(x)
            val neg = limiter.processSample(-x)
            assertTrue("Output $pos must be <= ceiling 0.98", pos <= 0.98f)
            assertTrue("Output $pos must exceed threshold 0.85", pos > 0.85f)
            assertTrue("Limiter must be monotonically non-decreasing", pos >= previous)
            assertEquals("Limiter must be odd symmetric", -pos, neg, 1e-6f)
            previous = pos
        }
        assertEquals((testInputs.size * 2).toLong(), limiter.limitedSampleCount)
    }

    @Test
    fun handlesNonFiniteInputsSafelyAndResetsCounter() {
        val limiter = SoftClipLimiter(threshold = 0.85f, ceiling = 0.98f)
        assertEquals(0f, limiter.processSample(Float.NaN), 1e-6f)
        assertEquals(0.98f, limiter.processSample(Float.POSITIVE_INFINITY), 1e-6f)
        assertEquals(-0.98f, limiter.processSample(Float.NEGATIVE_INFINITY), 1e-6f)
        assertTrue(abs(limiter.limitedSampleCount) == 2L)

        limiter.reset()
        assertEquals(0L, limiter.limitedSampleCount)
    }
}
