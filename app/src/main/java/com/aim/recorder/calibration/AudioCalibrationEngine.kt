package com.aim.recorder.calibration

import com.aim.recorder.dsp.AudioDspPipeline
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class AudioSourceCandidate(
    val wireName: String,
    val displayName: String
) {
    VOICE_RECOGNITION("VOICE_RECOGNITION", "Voice Recognition"),
    VOICE_COMMUNICATION("VOICE_COMMUNICATION", "Voice Communication"),
    MIC("MIC", "Standard Microphone"),
    UNPROCESSED("UNPROCESSED", "Unprocessed Audio")
}

enum class CalibrationGrade {
    EXCELLENT,
    GOOD,
    FAIR,
    POOR
}

data class SourceCalibrationResult(
    val source: AudioSourceCandidate,
    val noiseFloorDb: Float,
    val signalRmsDb: Float,
    val peakDb: Float,
    val snrDb: Float,
    val clippingRatio: Float,
    val clippedSampleCount: Int,
    val recommendedAgcDb: Int,
    val grade: CalibrationGrade,
    val compositeScore: Float,
    val rationale: String
)

data class CalibrationRecommendation(
    val recommendedSource: AudioSourceCandidate,
    val recommendedAgcDb: Int,
    val bestResult: SourceCalibrationResult,
    val rankedResults: List<SourceCalibrationResult>,
    val summary: String
)

/**
 * Pure-JVM audio quality analyzer powering the 30-second Audio Calibration Wizard.
 *
 * Empirically evaluates handset AudioSource candidates for SNR, speech loudness,
 * clipping distortion, and optimal Adaptive AGC lift (+6..+20 dB).
 */
class AudioCalibrationEngine(
    private val targetSpeechRmsDb: Float = -16f,
    private val clipThresholdPcm16: Int = 32_112 // ~98% of full-scale Int16
) {

    fun analyzeSource(
        source: AudioSourceCandidate,
        ambientNoisePcm16: ShortArray,
        speechPcm16: ShortArray
    ): SourceCalibrationResult {
        val noiseStats = measureBuffer(ambientNoisePcm16)
        val speechStats = measureBuffer(speechPcm16)
        return buildResult(
            source = source,
            noiseFloorDb = noiseStats.rmsDb,
            signalRmsDb = speechStats.rmsDb,
            peakDb = speechStats.peakDb,
            clippedSamples = speechStats.clippedSamples,
            totalSpeechSamples = speechPcm16.size
        )
    }

    /**
     * Analyzes a single continuous capture containing both quiet pauses and speech
     * by splitting into 20 ms frames and estimating noise floor (15th percentile)
     * and active speech RMS (85th percentile).
     */
    fun analyzeCombinedCapture(
        source: AudioSourceCandidate,
        pcm16: ShortArray,
        sampleRateHz: Int = 32_000
    ): SourceCalibrationResult {
        if (pcm16.isEmpty()) {
            return buildResult(
                source = source,
                noiseFloorDb = AudioDspPipeline.SILENCE_FLOOR_DB,
                signalRmsDb = AudioDspPipeline.SILENCE_FLOOR_DB,
                peakDb = AudioDspPipeline.SILENCE_FLOOR_DB,
                clippedSamples = 0,
                totalSpeechSamples = 0
            )
        }

        val frameSize = ((sampleRateHz * 20) / 1000).coerceAtLeast(1)
        val frameRmsDb = mutableListOf<Float>()
        var peakAbs = 0
        var clippedCount = 0

        var offset = 0
        while (offset < pcm16.size) {
            val end = (offset + frameSize).coerceAtMost(pcm16.size)
            val count = end - offset
            var sumSq = 0.0
            for (i in offset until end) {
                val sample = pcm16[i].toInt()
                val absSample = abs(sample)
                if (absSample > peakAbs) peakAbs = absSample
                if (absSample >= clipThresholdPcm16) clippedCount++
                val f = sample / 32768.0
                sumSq += f * f
            }
            frameRmsDb.add(AudioDspPipeline.linearToDb(sqrt(sumSq / count)))
            offset = end
        }

        frameRmsDb.sort()
        val noiseIdx = ((frameRmsDb.size - 1) * 0.15f).roundToInt().coerceIn(0, frameRmsDb.lastIndex)
        val speechIdx = ((frameRmsDb.size - 1) * 0.85f).roundToInt().coerceIn(0, frameRmsDb.lastIndex)

        return buildResult(
            source = source,
            noiseFloorDb = frameRmsDb[noiseIdx],
            signalRmsDb = frameRmsDb[speechIdx],
            peakDb = AudioDspPipeline.linearToDb(peakAbs / 32768.0),
            clippedSamples = clippedCount,
            totalSpeechSamples = pcm16.size
        )
    }

    fun recommendBest(results: List<SourceCalibrationResult>): CalibrationRecommendation {
        require(results.isNotEmpty()) { "At least one SourceCalibrationResult is required" }

        val ranked = results.sortedWith(
            compareByDescending<SourceCalibrationResult> { it.compositeScore }
                .thenByDescending { it.snrDb }
                .thenBy { it.clippingRatio }
        )
        val best = ranked.first()
        val summary = "${best.source.displayName} selected (${best.grade}, " +
            "SNR ${"%.1f".format(best.snrDb)} dB, AGC +${best.recommendedAgcDb} dB)"

        return CalibrationRecommendation(
            recommendedSource = best.source,
            recommendedAgcDb = best.recommendedAgcDb,
            bestResult = best,
            rankedResults = ranked,
            summary = summary
        )
    }

    private fun buildResult(
        source: AudioSourceCandidate,
        noiseFloorDb: Float,
        signalRmsDb: Float,
        peakDb: Float,
        clippedSamples: Int,
        totalSpeechSamples: Int
    ): SourceCalibrationResult {
        val clippingRatio = if (totalSpeechSamples > 0) {
            clippedSamples.toFloat() / totalSpeechSamples.toFloat()
        } else {
            0f
        }
        val snrDb = (signalRmsDb - noiseFloorDb).coerceAtLeast(0f)
        val recommendedAgcDb = (targetSpeechRmsDb - signalRmsDb)
            .roundToInt()
            .coerceIn(MIN_RECOMMENDED_AGC_DB, MAX_RECOMMENDED_AGC_DB)

        if (totalSpeechSamples == 0 || signalRmsDb <= DEAD_SIGNAL_DB) {
            return SourceCalibrationResult(
                source = source,
                noiseFloorDb = noiseFloorDb,
                signalRmsDb = signalRmsDb,
                peakDb = peakDb,
                snrDb = 0f,
                clippingRatio = clippingRatio,
                clippedSampleCount = clippedSamples,
                recommendedAgcDb = MAX_RECOMMENDED_AGC_DB,
                grade = CalibrationGrade.POOR,
                compositeScore = 0f,
                rationale = "No usable speech signal detected (source appears muted or blocked)."
            )
        }

        // SNR drives up to 75 points (30+ dB SNR saturates to full marks).
        val snrScore = (snrDb / 30f).coerceIn(0f, 1f) * 75f

        // Speech level bonus (up to 25 points) peaks near -16 dBFS, penalizing very quiet capture.
        val levelDistance = abs(signalRmsDb - targetSpeechRmsDb)
        val levelScore = (1f - (levelDistance / 36f)).coerceIn(0f, 1f) * 25f

        // Heavy penalty for digital clipping (> 0.5% clipped samples degrades Whisper WER).
        val clipPenalty = if (clippingRatio > 0.002f) {
            ((clippingRatio - 0.002f) * 800f).coerceAtMost(65f)
        } else {
            0f
        }

        val compositeScore = (snrScore + levelScore - clipPenalty).coerceIn(0f, 100f)

        val grade = when {
            clippingRatio >= 0.05f -> CalibrationGrade.POOR
            clippingRatio >= 0.015f && compositeScore >= 55f -> CalibrationGrade.FAIR
            compositeScore >= 80f && snrDb >= 20f -> CalibrationGrade.EXCELLENT
            compositeScore >= 60f && snrDb >= 12f -> CalibrationGrade.GOOD
            compositeScore >= 35f -> CalibrationGrade.FAIR
            else -> CalibrationGrade.POOR
        }

        val rationale = when {
            clippingRatio >= 0.015f -> "Heavy clipping detected (${"%.1f".format(clippingRatio * 100f)}%); lower gain or choose another source."
            snrDb < 10f -> "High noise floor relative to speech (SNR ${"%.1f".format(snrDb)} dB)."
            signalRmsDb < -36f -> "Clean signal but quiet (${"%.1f".format(signalRmsDb)} dBFS); AGC +${recommendedAgcDb} dB recommended."
            else -> "Clean dynamic range (SNR ${"%.1f".format(snrDb)} dB, clipping ${"%.2f".format(clippingRatio * 100f)}%)."
        }

        return SourceCalibrationResult(
            source = source,
            noiseFloorDb = noiseFloorDb,
            signalRmsDb = signalRmsDb,
            peakDb = peakDb,
            snrDb = snrDb,
            clippingRatio = clippingRatio,
            clippedSampleCount = clippedSamples,
            recommendedAgcDb = recommendedAgcDb,
            grade = grade,
            compositeScore = compositeScore,
            rationale = rationale
        )
    }

    private fun measureBuffer(samples: ShortArray): BufferStats {
        if (samples.isEmpty()) {
            return BufferStats(
                rmsDb = AudioDspPipeline.SILENCE_FLOOR_DB,
                peakDb = AudioDspPipeline.SILENCE_FLOOR_DB,
                clippedSamples = 0
            )
        }
        var sumSq = 0.0
        var peakAbs = 0
        var clipped = 0
        for (s in samples) {
            val v = s.toInt()
            val absV = abs(v)
            if (absV > peakAbs) peakAbs = absV
            if (absV >= clipThresholdPcm16) clipped++
            val f = v / 32768.0
            sumSq += f * f
        }
        val rms = sqrt(sumSq / samples.size)
        return BufferStats(
            rmsDb = AudioDspPipeline.linearToDb(rms),
            peakDb = AudioDspPipeline.linearToDb(peakAbs / 32768.0),
            clippedSamples = clipped
        )
    }

    private data class BufferStats(
        val rmsDb: Float,
        val peakDb: Float,
        val clippedSamples: Int
    )

    companion object {
        private const val DEAD_SIGNAL_DB = -70f
        const val MIN_RECOMMENDED_AGC_DB = 6
        const val MAX_RECOMMENDED_AGC_DB = 20
    }
}
