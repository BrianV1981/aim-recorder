package com.aim.recorder.dsp

import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Pure-JVM Noise-Gated Adaptive Automatic Gain Control (AGC).
 *
 * Tuned for non-root Android call capture where far-end earpiece audio arrives
 * 12-20 dB quieter than the near-end microphone voice:
 * - Fast attack (default 5 ms) immediately pulls gain down on loud near-end onset.
 * - Smooth release (default 250 ms) gently lifts quiet far-end voices (+6..+20 dB).
 * - Noise gate (default -48 dBFS) prevents boosting room hiss during silence.
 */
class AdaptiveAgcProcessor(
    val sampleRateHz: Int = 32_000,
    val targetRmsDb: Float = -16f,
    val minGainDb: Float = 0f,
    val maxGainDb: Float = 14f,
    val noiseGateThresholdDb: Float = -48f,
    val attackMs: Float = 5f,
    val releaseMs: Float = 250f,
    val rmsWindowMs: Float = 10f
) {
    private val targetLinear: Double
    private val minGainLinear: Double
    private val maxGainLinear: Double
    private val noiseGateLinear: Double

    private val rmsAlpha: Double
    private val attackAlpha: Double
    private val releaseAlpha: Double

    private var envRmsSquared: Double = 0.0
    private var currentGainLinear: Double = 1.0

    val currentGainDb: Float
        get() = (20.0 * log10(currentGainLinear.coerceAtLeast(1e-9))).toFloat()

    init {
        require(sampleRateHz > 0) { "sampleRateHz must be positive, was $sampleRateHz" }
        require(maxGainDb >= minGainDb) { "maxGainDb ($maxGainDb) must be >= minGainDb ($minGainDb)" }
        require(attackMs > 0f && releaseMs > 0f && rmsWindowMs > 0f) {
            "attackMs, releaseMs, and rmsWindowMs must be positive"
        }

        targetLinear = dbToLinear(targetRmsDb.toDouble())
        minGainLinear = dbToLinear(minGainDb.toDouble())
        maxGainLinear = dbToLinear(maxGainDb.toDouble())
        noiseGateLinear = dbToLinear(noiseGateThresholdDb.toDouble())

        rmsAlpha = timeConstantToAlpha(sampleRateHz, rmsWindowMs.toDouble())
        attackAlpha = timeConstantToAlpha(sampleRateHz, attackMs.toDouble())
        releaseAlpha = timeConstantToAlpha(sampleRateHz, releaseMs.toDouble())
        currentGainLinear = 1.0.coerceIn(minGainLinear, maxGainLinear)
    }

    fun processSample(sample: Float): Float {
        val x = if (sample.isFinite()) sample.toDouble() else 0.0
        envRmsSquared += rmsAlpha * (x * x - envRmsSquared)
        val rms = sqrt(envRmsSquared.coerceAtLeast(0.0))

        val desiredGain = if (rms < noiseGateLinear) {
            1.0.coerceIn(minGainLinear, maxGainLinear)
        } else {
            (targetLinear / rms).coerceIn(minGainLinear, maxGainLinear)
        }

        val alpha = if (desiredGain < currentGainLinear) attackAlpha else releaseAlpha
        currentGainLinear += alpha * (desiredGain - currentGainLinear)

        return (x * currentGainLinear).toFloat()
    }

    fun processBlock(samples: FloatArray, length: Int = samples.size) {
        val count = length.coerceIn(0, samples.size)
        for (i in 0 until count) {
            samples[i] = processSample(samples[i])
        }
    }

    fun reset() {
        envRmsSquared = 0.0
        currentGainLinear = 1.0.coerceIn(minGainLinear, maxGainLinear)
    }

    companion object {
        internal fun dbToLinear(db: Double): Double = 10.0.pow(db / 20.0)

        internal fun timeConstantToAlpha(sampleRateHz: Int, timeMs: Double): Double {
            val samples = sampleRateHz.toDouble() * (timeMs / 1000.0)
            return 1.0 - exp(-1.0 / samples.coerceAtLeast(1.0))
        }
    }
}
