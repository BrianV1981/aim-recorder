package com.aim.recorder.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-JVM 2nd-order Butterworth High-Pass Filter (Direct Form II Transposed).
 *
 * Default 80 Hz cutoff removes low-frequency pocket/handling rumble, wind noise,
 * and DC offset before AGC and Whisper speech transcription while preserving
 * human vocal fundamentals and formants untouched.
 */
class BiquadHighPassFilter(
    val sampleRateHz: Int = 32_000,
    val cutoffHz: Double = 80.0,
    val q: Double = 1.0 / sqrt(2.0)
) {
    private val b0: Double
    private val b1: Double
    private val b2: Double
    private val a1: Double
    private val a2: Double

    private var z1: Double = 0.0
    private var z2: Double = 0.0

    init {
        require(sampleRateHz > 0) { "sampleRateHz must be positive, was $sampleRateHz" }
        require(cutoffHz > 0.0 && cutoffHz < sampleRateHz / 2.0) {
            "cutoffHz ($cutoffHz) must be between 0 and Nyquist (${sampleRateHz / 2.0})"
        }
        require(q > 0.0) { "q must be positive, was $q" }

        val omega = 2.0 * PI * cutoffHz / sampleRateHz.toDouble()
        val cosOmega = cos(omega)
        val sinOmega = sin(omega)
        val alpha = sinOmega / (2.0 * q)

        val rawB0 = (1.0 + cosOmega) / 2.0
        val rawB1 = -(1.0 + cosOmega)
        val rawB2 = (1.0 + cosOmega) / 2.0
        val rawA0 = 1.0 + alpha
        val rawA1 = -2.0 * cosOmega
        val rawA2 = 1.0 - alpha

        b0 = rawB0 / rawA0
        b1 = rawB1 / rawA0
        b2 = rawB2 / rawA0
        a1 = rawA1 / rawA0
        a2 = rawA2 / rawA0
    }

    fun processSample(sample: Float): Float {
        val x = if (sample.isFinite()) sample.toDouble() else 0.0
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y.toFloat()
    }

    fun processBlock(samples: FloatArray, length: Int = samples.size) {
        val count = length.coerceIn(0, samples.size)
        for (i in 0 until count) {
            samples[i] = processSample(samples[i])
        }
    }

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }
}
