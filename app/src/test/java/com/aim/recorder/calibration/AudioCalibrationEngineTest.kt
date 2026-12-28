package com.aim.recorder.calibration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class AudioCalibrationEngineTest {

    private fun tonePcm16(
        rmsDb: Double,
        freqHz: Double = 700.0,
        sampleRateHz: Int = 32_000,
        sampleCount: Int = 6_400
    ): ShortArray {
        val peak = 10.0.pow(rmsDb / 20.0) * sqrt(2.0)
        return ShortArray(sampleCount) { n ->
            val v = (peak * sin(2.0 * PI * freqHz * n / sampleRateHz)).coerceIn(-1.0, 1.0)
            (v * 32767.0).roundToInt().toShort()
        }
    }

    @Test
    fun gradesCleanHighSnrSourceAsExcellentAndDerivesAgcGain() {
        val engine = AudioCalibrationEngine()
        val ambient = tonePcm16(rmsDb = -58.0, freqHz = 120.0)
        val speech = tonePcm16(rmsDb = -28.0, freqHz = 650.0)

        val result = engine.analyzeSource(
            source = AudioSourceCandidate.VOICE_RECOGNITION,
            ambientNoisePcm16 = ambient,
            speechPcm16 = speech
        )

        assertEquals(30f, result.snrDb, 1.0f)
        assertEquals(0f, result.clippingRatio, 0.0001f)
        assertEquals(12, result.recommendedAgcDb)
        assertEquals(CalibrationGrade.EXCELLENT, result.grade)
        assertTrue("Expected score >= 85, was ${result.compositeScore}", result.compositeScore >= 85f)
    }

    @Test
    fun selectsCleanSourceOverClippedNoisyAndMutedCandidates() {
        val engine = AudioCalibrationEngine()

        val cleanVoiceRec = engine.analyzeSource(
            source = AudioSourceCandidate.VOICE_RECOGNITION,
            ambientNoisePcm16 = tonePcm16(rmsDb = -56.0),
            speechPcm16 = tonePcm16(rmsDb = -24.0)
        )

        val noisyMic = engine.analyzeSource(
            source = AudioSourceCandidate.MIC,
            ambientNoisePcm16 = tonePcm16(rmsDb = -30.0),
            speechPcm16 = tonePcm16(rmsDb = -22.0)
        )

        val clippedSamples = ShortArray(6_400) { i -> if (i % 4 == 0) Short.MAX_VALUE else 16000 }
        val clippedVoiceComm = engine.analyzeSource(
            source = AudioSourceCandidate.VOICE_COMMUNICATION,
            ambientNoisePcm16 = tonePcm16(rmsDb = -56.0),
            speechPcm16 = clippedSamples
        )

        val deadUnprocessed = engine.analyzeSource(
            source = AudioSourceCandidate.UNPROCESSED,
            ambientNoisePcm16 = ShortArray(6_400),
            speechPcm16 = ShortArray(6_400)
        )

        assertEquals(CalibrationGrade.POOR, deadUnprocessed.grade)
        assertEquals(0f, deadUnprocessed.compositeScore, 0.001f)
        assertTrue("Clipped source should show high clipping ratio", clippedVoiceComm.clippingRatio >= 0.24f)

        val recommendation = engine.recommendBest(
            listOf(noisyMic, clippedVoiceComm, deadUnprocessed, cleanVoiceRec)
        )
        assertEquals(AudioSourceCandidate.VOICE_RECOGNITION, recommendation.recommendedSource)
        assertEquals(AudioSourceCandidate.UNPROCESSED, recommendation.rankedResults.last().source)
    }

    @Test
    fun analyzesCombinedCaptureWithSilenceAndSpeechSegments() {
        val engine = AudioCalibrationEngine()
        val noiseSegment = tonePcm16(rmsDb = -54.0, sampleCount = 16_000) // 0.5s ambient
        val speechSegment = tonePcm16(rmsDb = -22.0, sampleCount = 16_000) // 0.5s speech
        val combined = ShortArray(noiseSegment.size + speechSegment.size)
        noiseSegment.copyInto(combined, 0)
        speechSegment.copyInto(combined, noiseSegment.size)

        val result = engine.analyzeCombinedCapture(
            source = AudioSourceCandidate.VOICE_RECOGNITION,
            pcm16 = combined,
            sampleRateHz = 32_000
        )

        assertEquals(-54f, result.noiseFloorDb, 1.5f)
        assertEquals(-22f, result.signalRmsDb, 1.5f)
        assertEquals(32f, result.snrDb, 2.0f)
        assertEquals(CalibrationGrade.EXCELLENT, result.grade)
    }
}
