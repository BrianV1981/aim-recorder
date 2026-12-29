package com.aim.recorder.dsp

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class DspConfig(
    val sampleRateHz: Int = 32_000,
    val enableHighPass: Boolean = true,
    val highPassCutoffHz: Double = 80.0,
    val enableAgc: Boolean = true,
    val agcTargetRmsDb: Float = -16f,
    val agcMinGainDb: Float = 0f,
    val agcMaxGainDb: Float = 14f,
    val agcNoiseGateDb: Float = -48f,
    val agcAttackMs: Float = 5f,
    val agcReleaseMs: Float = 250f,
    val agcRmsWindowMs: Float = 10f,
    val agcNoiseGateCloseDb: Float = agcNoiseGateDb,
    val agcGateFloorGainDb: Float = agcMinGainDb,
    val agcGateHoldMs: Float = 0f,
    val agcGateReleaseMs: Float = agcReleaseMs,
    val enableLimiter: Boolean = true,
    val limiterThreshold: Float = 0.85f,
    val limiterCeiling: Float = 0.98f
)

data class DspFrameMetrics(
    val sampleCount: Int,
    val inputRmsDb: Float,
    val outputRmsDb: Float,
    val peakDb: Float,
    val appliedAgcGainDb: Float,
    val limitedSamples: Int,
    val normalizedLevel: Float
)

/**
 * Pure-JVM real-time PCM-16 DSP chain:
 * PCM-16 -> 80 Hz Butterworth HPF -> Noise-Gated Adaptive AGC -> tanh Soft Limiter -> PCM-16 + RMS Meter.
 */
class AudioDspPipeline(
    val config: DspConfig = DspConfig()
) {
    private val highPassFilter = BiquadHighPassFilter(
        sampleRateHz = config.sampleRateHz,
        cutoffHz = config.highPassCutoffHz
    )
    private val agcProcessor = AdaptiveAgcProcessor(
        sampleRateHz = config.sampleRateHz,
        targetRmsDb = config.agcTargetRmsDb,
        minGainDb = config.agcMinGainDb,
        maxGainDb = config.agcMaxGainDb,
        noiseGateThresholdDb = config.agcNoiseGateDb,
        attackMs = config.agcAttackMs,
        releaseMs = config.agcReleaseMs,
        rmsWindowMs = config.agcRmsWindowMs,
        noiseGateCloseDb = config.agcNoiseGateCloseDb,
        gateFloorGainDb = config.agcGateFloorGainDb,
        gateHoldMs = config.agcGateHoldMs,
        gateReleaseMs = config.agcGateReleaseMs
    )
    private val softClipLimiter = SoftClipLimiter(
        threshold = config.limiterThreshold,
        ceiling = config.limiterCeiling
    )

    private var scratchFloatBuffer = FloatArray(0)

    fun processPcm16(samples: ShortArray, length: Int = samples.size): Pair<ShortArray, DspFrameMetrics> {
        val count = length.coerceIn(0, samples.size)
        val copy = samples.copyOf(count)
        val metrics = processPcm16InPlace(copy, count)
        return copy to metrics
    }

    fun processPcm16InPlace(samples: ShortArray, length: Int = samples.size): DspFrameMetrics {
        val count = length.coerceIn(0, samples.size)
        if (count == 0) {
            return DspFrameMetrics(
                sampleCount = 0,
                inputRmsDb = SILENCE_FLOOR_DB,
                outputRmsDb = SILENCE_FLOOR_DB,
                peakDb = SILENCE_FLOOR_DB,
                appliedAgcGainDb = if (config.enableAgc) agcProcessor.currentGainDb else 0f,
                limitedSamples = 0,
                normalizedLevel = 0f
            )
        }

        if (scratchFloatBuffer.size < count) {
            scratchFloatBuffer = FloatArray(count)
        }
        val buf = scratchFloatBuffer

        var inSumSq = 0.0
        for (i in 0 until count) {
            val f = pcm16ToFloat(samples[i])
            buf[i] = f
            inSumSq += f.toDouble() * f.toDouble()
        }

        if (config.enableHighPass) {
            highPassFilter.processBlock(buf, count)
        }
        if (config.enableAgc) {
            agcProcessor.processBlock(buf, count)
        }
        val limitedCount = if (config.enableLimiter) {
            softClipLimiter.processBlock(buf, count)
        } else {
            0
        }

        var outSumSq = 0.0
        var outPeak = 0.0
        for (i in 0 until count) {
            val clamped = buf[i].coerceIn(-1.0f, 1.0f)
            val absVal = abs(clamped.toDouble())
            if (absVal > outPeak) outPeak = absVal
            outSumSq += clamped.toDouble() * clamped.toDouble()
            samples[i] = floatToPcm16(clamped)
        }

        val inputRmsDb = linearToDb(sqrt(inSumSq / count))
        val outputRmsDb = linearToDb(sqrt(outSumSq / count))
        val peakDb = linearToDb(outPeak)
        val normalizedLevel = ((outputRmsDb - METER_MIN_DB) / (0f - METER_MIN_DB)).coerceIn(0f, 1f)

        return DspFrameMetrics(
            sampleCount = count,
            inputRmsDb = inputRmsDb,
            outputRmsDb = outputRmsDb,
            peakDb = peakDb,
            appliedAgcGainDb = if (config.enableAgc) agcProcessor.currentGainDb else 0f,
            limitedSamples = limitedCount,
            normalizedLevel = normalizedLevel
        )
    }

    fun reset() {
        highPassFilter.reset()
        agcProcessor.reset()
        softClipLimiter.reset()
    }

    companion object {
        const val SILENCE_FLOOR_DB = -96f
        private const val METER_MIN_DB = -60f
        private const val PCM16_SCALE = 32768.0f

        fun pcm16ToFloat(sample: Short): Float {
            return (sample.toFloat() / PCM16_SCALE).coerceIn(-1.0f, 1.0f)
        }

        fun floatToPcm16(sample: Float): Short {
            if (!sample.isFinite()) return 0
            val scaled = (sample.coerceIn(-1.0f, 1.0f) * 32767.0f).roundToInt()
            return scaled.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

        fun linearToDb(linear: Double): Float {
            if (linear <= 1e-5) return SILENCE_FLOOR_DB
            return (20.0 * log10(linear)).toFloat().coerceAtLeast(SILENCE_FLOOR_DB)
        }
    }
}
