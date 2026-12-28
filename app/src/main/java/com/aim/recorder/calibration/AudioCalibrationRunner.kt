package com.aim.recorder.calibration

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.aim.recorder.dsp.AudioDspPipeline
import kotlin.math.min

data class CalibrationProgress(
    val currentSource: AudioSourceCandidate,
    val stepIndex: Int,
    val totalSteps: Int,
    val phaseLabel: String,
    val liveLevel: Float
)

/**
 * Live handset audio sweep runner for the Audio Calibration Wizard.
 *
 * Captures a short window (ambient + speech) across each candidate AudioSource on the
 * user's exact handset and evaluates them through the pure-JVM AudioCalibrationEngine.
 */
class AudioCalibrationRunner(
    private val engine: AudioCalibrationEngine = AudioCalibrationEngine(),
    private val sampleRateHz: Int = 32_000,
    private val captureDurationMsPerSource: Int = 2_400
) {
    @SuppressLint("MissingPermission")
    fun runSweep(
        candidates: List<AudioSourceCandidate> = AudioSourceCandidate.entries,
        onProgress: (CalibrationProgress) -> Unit
    ): CalibrationRecommendation {
        val results = mutableListOf<SourceCalibrationResult>()
        val total = candidates.size

        candidates.forEachIndexed { index, candidate ->
            onProgress(
                CalibrationProgress(
                    currentSource = candidate,
                    stepIndex = index + 1,
                    totalSteps = total,
                    phaseLabel = "Testing ${candidate.displayName} — speak normally & pause briefly",
                    liveLevel = 0.05f
                )
            )
            val buffer = captureSamplesForSource(candidate) { level ->
                onProgress(
                    CalibrationProgress(
                        currentSource = candidate,
                        stepIndex = index + 1,
                        totalSteps = total,
                        phaseLabel = "Listening on ${candidate.displayName}...",
                        liveLevel = level
                    )
                )
            }
            results.add(engine.analyzeCombinedCapture(candidate, buffer, sampleRateHz))
        }

        return engine.recommendBest(results)
    }

    @SuppressLint("MissingPermission")
    private fun captureSamplesForSource(
        candidate: AudioSourceCandidate,
        onLevel: (Float) -> Unit
    ): ShortArray {
        val androidSource = when (candidate) {
            AudioSourceCandidate.VOICE_RECOGNITION -> MediaRecorder.AudioSource.VOICE_RECOGNITION
            AudioSourceCandidate.VOICE_COMMUNICATION -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
            AudioSourceCandidate.MIC -> MediaRecorder.AudioSource.MIC
            AudioSourceCandidate.UNPROCESSED -> MediaRecorder.AudioSource.UNPROCESSED
        }

        val minBuf = AudioRecord.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return ShortArray(0)

        val record = runCatching {
            AudioRecord(
                androidSource,
                sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf * 2, sampleRateHz / 5)
            )
        }.getOrNull() ?: return ShortArray(0)

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return ShortArray(0)
        }

        val totalSamples = (sampleRateHz * captureDurationMsPerSource) / 1000
        val collected = ShortArray(totalSamples)
        val chunkSize = (sampleRateHz / 20).coerceAtLeast(320) // 50 ms meter chunks
        var offset = 0

        try {
            record.startRecording()
            while (offset < totalSamples && !Thread.currentThread().isInterrupted) {
                val toRead = min(chunkSize, totalSamples - offset)
                val read = record.read(collected, offset, toRead)
                if (read <= 0) break

                var sumSq = 0.0
                for (i in offset until offset + read) {
                    val f = collected[i] / 32768.0
                    sumSq += f * f
                }
                val rmsDb = AudioDspPipeline.linearToDb(kotlin.math.sqrt(sumSq / read))
                val norm = ((rmsDb + 60f) / 60f).coerceIn(0.04f, 1f)
                onLevel(norm)
                offset += read
            }
            runCatching { record.stop() }
        } finally {
            record.release()
        }

        return if (offset == totalSamples) collected else collected.copyOf(offset)
    }
}
