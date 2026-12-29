package com.aim.recorder.dsp

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10

/**
 * Pure-JVM Soft-Knee, Hangover-Stabilized Adaptive Automatic Gain Control (AGC).
 *
 * Engineered for non-root Android call & field voice memo capture:
 * - Decibel-domain smoothing provides uniform perceptual leveling across wide (+0..+38 dB) ranges.
 * - Speech hangover ([gateHoldMs]) freezes gain across brief syllable dips & inter-word pauses,
 *   eliminating mid-sentence gate-chatter volume pumping on low-level MODE_IN_CALL streams.
 * - Dedicated [gateReleaseMs] & soft-knee hysteresis ([noiseGateCloseDb]..[noiseGateThresholdDb])
 *   gently settle sustained silence to [gateFloorGainDb] without ever slamming gain via [attackMs].
 */
class AdaptiveAgcProcessor(
    val sampleRateHz: Int = 32_000,
    val targetRmsDb: Float = -16f,
    val minGainDb: Float = 0f,
    val maxGainDb: Float = 14f,
    val noiseGateThresholdDb: Float = -48f,
    val attackMs: Float = 5f,
    val releaseMs: Float = 250f,
    val rmsWindowMs: Float = 10f,
    val noiseGateCloseDb: Float = noiseGateThresholdDb,
    val gateFloorGainDb: Float = minGainDb,
    val gateHoldMs: Float = 0f,
    val gateReleaseMs: Float = releaseMs
) {
    private val targetDb: Double = targetRmsDb.toDouble()
    private val minGainDbDouble: Double = minGainDb.toDouble()
    private val maxGainDbDouble: Double = maxGainDb.toDouble()
    private val gateOpenDb: Double = noiseGateThresholdDb.toDouble()
    private val gateCloseDb: Double = minOf(noiseGateCloseDb, noiseGateThresholdDb).toDouble()
    private val kneeSpanDb: Double = (gateOpenDb - gateCloseDb).coerceAtLeast(0.0)
    private val effectiveFloorGainDb: Double = gateFloorGainDb.toDouble().coerceIn(minGainDbDouble, maxGainDbDouble)
    private val gateHoldSamples: Int

    private val rmsAlpha: Double
    private val attackAlpha: Double
    private val releaseAlpha: Double
    private val gateReleaseAlpha: Double

    private var envRmsSquared: Double = 0.0
    private var currentGainDbInternal: Double = effectiveFloorGainDb
    private var holdSamplesRemaining: Int = 0

    val currentGainDb: Float
        get() = currentGainDbInternal.toFloat()

    init {
        require(sampleRateHz > 0) { "sampleRateHz must be positive, was $sampleRateHz" }
        require(maxGainDb >= minGainDb) { "maxGainDb ($maxGainDb) must be >= minGainDb ($minGainDb)" }
        require(attackMs > 0f && releaseMs > 0f && rmsWindowMs > 0f && gateReleaseMs > 0f) {
            "attackMs, releaseMs, rmsWindowMs, and gateReleaseMs must be positive"
        }
        require(gateHoldMs >= 0f) { "gateHoldMs must be >= 0, was $gateHoldMs" }

        gateHoldSamples = ((sampleRateHz.toDouble() * gateHoldMs.toDouble()) / 1000.0).toInt().coerceAtLeast(0)
        rmsAlpha = timeConstantToAlpha(sampleRateHz, rmsWindowMs.toDouble())
        attackAlpha = timeConstantToAlpha(sampleRateHz, attackMs.toDouble())
        releaseAlpha = timeConstantToAlpha(sampleRateHz, releaseMs.toDouble())
        gateReleaseAlpha = timeConstantToAlpha(sampleRateHz, gateReleaseMs.toDouble())
    }

    fun processSample(sample: Float): Float {
        val x = if (sample.isFinite()) sample.toDouble() else 0.0
        envRmsSquared += rmsAlpha * (x * x - envRmsSquared)
        val rmsDb = if (envRmsSquared <= MIN_RMS_SQUARED) {
            MIN_RMS_DB
        } else {
            10.0 * log10(envRmsSquared)
        }

        val desiredGainDb: Double
        val alpha: Double

        if (rmsDb >= gateOpenDb) {
            holdSamplesRemaining = gateHoldSamples
            desiredGainDb = (targetDb - rmsDb).coerceIn(minGainDbDouble, maxGainDbDouble)
            alpha = if (desiredGainDb < currentGainDbInternal) attackAlpha else releaseAlpha
        } else if (rmsDb >= gateCloseDb && kneeSpanDb > 0.0) {
            val t = (rmsDb - gateCloseDb) / kneeSpanDb
            val activeTargetGainDb = (targetDb - rmsDb).coerceIn(minGainDbDouble, maxGainDbDouble)
            val kneeGainDb = effectiveFloorGainDb + t * (activeTargetGainDb - effectiveFloorGainDb)
            if (holdSamplesRemaining > 0) {
                holdSamplesRemaining -= 1
                desiredGainDb = maxOf(currentGainDbInternal, kneeGainDb)
                alpha = releaseAlpha
            } else {
                desiredGainDb = kneeGainDb
                alpha = if (desiredGainDb < currentGainDbInternal) gateReleaseAlpha else releaseAlpha
            }
        } else {
            if (holdSamplesRemaining > 0) {
                holdSamplesRemaining -= 1
                desiredGainDb = currentGainDbInternal
                alpha = gateReleaseAlpha
            } else {
                desiredGainDb = effectiveFloorGainDb
                alpha = if (desiredGainDb < currentGainDbInternal) gateReleaseAlpha else releaseAlpha
            }
        }

        currentGainDbInternal += alpha * (desiredGainDb - currentGainDbInternal)
        val gainLinear = exp(currentGainDbInternal * LN10_OVER_20)
        return (x * gainLinear).toFloat()
    }

    fun processBlock(samples: FloatArray, length: Int = samples.size) {
        val count = length.coerceIn(0, samples.size)
        for (i in 0 until count) {
            samples[i] = processSample(samples[i])
        }
    }

    fun reset() {
        envRmsSquared = 0.0
        currentGainDbInternal = effectiveFloorGainDb
        holdSamplesRemaining = 0
    }

    companion object {
        private const val MIN_RMS_SQUARED = 1e-18
        private const val MIN_RMS_DB = -180.0
        private val LN10_OVER_20 = ln(10.0) / 20.0

        internal fun dbToLinear(db: Double): Double = exp(db * LN10_OVER_20)

        internal fun timeConstantToAlpha(sampleRateHz: Int, timeMs: Double): Double {
            val samples = sampleRateHz.toDouble() * (timeMs / 1000.0)
            return 1.0 - exp(-1.0 / samples.coerceAtLeast(1.0))
        }
    }
}
