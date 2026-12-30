package com.aim.recorder.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class WienerSpectralDenoiserTest {

    private fun dbToLin(db: Double): Double = 10.0.pow(db / 20.0)

    @Test
    fun unityBypassOverlapAddReconstructsOddLengthSignalWithZeroSampleLag() {
        val sr = 32_000
        val totalSamples = 73_331 // Non-multiple of 256/512 to exercise partial tail padding
        val input = FloatArray(totalSamples) { n ->
            (0.42 * sin(2.0 * PI * 440.0 * n / sr) + 0.18 * sin(2.0 * PI * 1_730.0 * n / sr)).toFloat()
        }

        val denoiser = WienerSpectralDenoiser(sampleRateHz = sr, bypassUnityMode = true)
        val output = FloatArray(totalSamples + 1024)
        var outCount = 0

        // Feed in irregular chunk sizes (e.g. 640-sample 20 ms frames)
        var offset = 0
        while (offset < totalSamples) {
            val step = minOf(640, totalSamples - offset)
            denoiser.pushSamples(input, offset, step) { hop, len ->
                System.arraycopy(hop, 0, output, outCount, len)
                outCount += len
            }
            offset += step
        }
        denoiser.finish { hop, len ->
            System.arraycopy(hop, 0, output, outCount, len)
            outCount += len
        }

        assertEquals("Exact 1:1 sample count must be preserved", totalSamples, outCount)
        var maxErr = 0f
        for (i in 0 until totalSamples) {
            val err = abs(input[i] - output[i])
            if (err > maxErr) maxErr = err
        }
        assertTrue("STFT overlap-add unity reconstruction error must be < 1e-4, was $maxErr", maxErr < 1e-4f)
    }

    @Test
    fun suppressesBroadbandWhiteFuzzByOver12DbWhilePreservingSpeechHarmonics() {
        val sr = 32_000
        val totalSamples = sr * 4 // 4.0 seconds (speech bursts + white thermal fuzz)
        val rng = Random(1234L)
        val noiseAmp = dbToLin(-38.0)

        val cleanVoice = FloatArray(totalSamples)
        val noisyInput = FloatArray(totalSamples)

        for (i in 0 until totalSamples) {
            // Alternate 0.55s multi-harmonic speech bursts with 0.25s inter-word pauses
            val posInCycle = i % (0.80 * sr).toInt()
            val speaking = posInCycle < (0.55 * sr).toInt()
            val voice = if (speaking) {
                0.14 * sin(2.0 * PI * 220.0 * i / sr) +
                    0.10 * sin(2.0 * PI * 440.0 * i / sr) +
                    0.07 * sin(2.0 * PI * 1_320.0 * i / sr) +
                    0.04 * sin(2.0 * PI * 2_640.0 * i / sr)
            } else {
                0.0
            }
            cleanVoice[i] = voice.toFloat()
            noisyInput[i] = (voice + rng.nextGaussian() * noiseAmp).coerceIn(-0.98, 0.98).toFloat()
        }

        val denoiser = WienerSpectralDenoiser(sampleRateHz = sr)
        val denoised = FloatArray(totalSamples)
        var outCount = 0

        var offset = 0
        while (offset < totalSamples) {
            val step = minOf(640, totalSamples - offset)
            denoiser.pushSamples(noisyInput, offset, step) { hop, len ->
                System.arraycopy(hop, 0, denoised, outCount, len)
                outCount += len
            }
            offset += step
        }
        denoiser.finish { hop, len ->
            System.arraycopy(hop, 0, denoised, outCount, len)
            outCount += len
        }
        assertEquals(totalSamples, outCount)

        // 1) Measure background white-fuzz power in the inter-word pause windows before vs after denoising
        var pauseNoisySq = 0.0
        var pauseDenoisedSq = 0.0
        var pauseSamples = 0
        var speechCleanSq = 0.0
        var speechDenoisedErrSq = 0.0
        var speechDenoisedSq = 0.0
        var speechSamples = 0

        for (i in (0.4 * sr).toInt() until (totalSamples - (0.2 * sr).toInt())) {
            val posInCycle = i % (0.80 * sr).toInt()
            if (posInCycle in (0.60 * sr).toInt() until (0.76 * sr).toInt()) {
                pauseNoisySq += noisyInput[i].toDouble() * noisyInput[i].toDouble()
                pauseDenoisedSq += denoised[i].toDouble() * denoised[i].toDouble()
                pauseSamples += 1
            } else if (posInCycle in (0.08 * sr).toInt() until (0.48 * sr).toInt()) {
                speechCleanSq += cleanVoice[i].toDouble() * cleanVoice[i].toDouble()
                speechDenoisedSq += denoised[i].toDouble() * denoised[i].toDouble()
                val diff = denoised[i].toDouble() - cleanVoice[i].toDouble()
                speechDenoisedErrSq += diff * diff
                speechSamples += 1
            }
        }

        val noisyPauseDb = 10.0 * log10(pauseNoisySq / pauseSamples)
        val denoisedPauseDb = 10.0 * log10((pauseDenoisedSq / pauseSamples).coerceAtLeast(1e-14))
        val fuzzReductionDb = noisyPauseDb - denoisedPauseDb

        val cleanSpeechDb = 10.0 * log10(speechCleanSq / speechSamples)
        val denoisedSpeechDb = 10.0 * log10(speechDenoisedSq / speechSamples)
        val speechPowerDeltaDb = abs(denoisedSpeechDb - cleanSpeechDb)

        assertTrue(
            "Expected >= 14 dB white-fuzz reduction in speech pauses, got $fuzzReductionDb dB ($noisyPauseDb -> $denoisedPauseDb)",
            fuzzReductionDb >= 14.0
        )
        assertTrue(
            "Expected vocal harmonic power preserved within 1.5 dB, delta was $speechPowerDeltaDb dB",
            speechPowerDeltaDb <= 1.5
        )
    }
}
