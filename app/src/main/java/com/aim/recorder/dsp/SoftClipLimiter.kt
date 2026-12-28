package com.aim.recorder.dsp

import kotlin.math.abs
import kotlin.math.tanh

/**
 * Pure-JVM smooth tanh Soft-Clip Limiter.
 *
 * Passes samples linearly below [threshold] for zero harmonic distortion during normal speech,
 * and smoothly compresses overdrive above [threshold] asymptotically toward [ceiling] (< 1.0)
 * with continuous first derivative at the knee so near-end transients never hard-clip.
 */
class SoftClipLimiter(
    val threshold: Float = 0.85f,
    val ceiling: Float = 0.98f
) {
    private val headroom: Double

    var limitedSampleCount: Long = 0L
        private set

    init {
        require(threshold > 0f && threshold < 1.0f) {
            "threshold must be in (0, 1), was $threshold"
        }
        require(ceiling > threshold && ceiling <= 1.0f) {
            "ceiling ($ceiling) must be > threshold ($threshold) and <= 1.0"
        }
        headroom = (ceiling - threshold).toDouble()
    }

    fun processSample(sample: Float): Float {
        if (sample.isNaN()) return 0f
        if (sample.isInfinite()) {
            limitedSampleCount++
            return if (sample > 0f) ceiling else -ceiling
        }

        val absX = abs(sample)
        if (absX <= threshold) {
            return sample
        }

        limitedSampleCount++
        val excess = (absX - threshold).toDouble()
        val shaped = threshold.toDouble() + headroom * tanh(excess / headroom)
        val bounded = shaped.coerceAtMost(ceiling.toDouble()).toFloat()
        return if (sample >= 0f) bounded else -bounded
    }

    fun processBlock(samples: FloatArray, length: Int = samples.size): Int {
        val count = length.coerceIn(0, samples.size)
        val before = limitedSampleCount
        for (i in 0 until count) {
            samples[i] = processSample(samples[i])
        }
        return (limitedSampleCount - before).toInt()
    }

    fun reset() {
        limitedSampleCount = 0L
    }
}
