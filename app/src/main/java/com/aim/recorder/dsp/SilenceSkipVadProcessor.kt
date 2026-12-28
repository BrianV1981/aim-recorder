package com.aim.recorder.dsp

import kotlin.math.log10
import kotlin.math.sqrt

data class SilenceSkipVadConfig(
    val sampleRateHz: Int = 32_000,
    val silenceThresholdDb: Float = DEFAULT_THRESHOLD_DB,
    val hangoverMs: Long = DEFAULT_HANGOVER_MS,
    val preSpeechLeadInMs: Long = DEFAULT_LEAD_IN_MS
) {
    init {
        require(sampleRateHz > 0) { "sampleRateHz must be positive" }
        require(silenceThresholdDb in -80f..-10f) { "silenceThresholdDb out of range: $silenceThresholdDb" }
        require(hangoverMs >= 0L) { "hangoverMs must be >= 0" }
        require(preSpeechLeadInMs >= 0L) { "preSpeechLeadInMs must be >= 0" }
    }

    companion object {
        const val DEFAULT_THRESHOLD_DB: Float = -44f
        const val DEFAULT_HANGOVER_MS: Long = 600L
        const val DEFAULT_LEAD_IN_MS: Long = 100L
        val THRESHOLD_PRESETS_DB: List<Int> = listOf(-50, -44, -38)
    }
}

data class VadFrameDecision(
    val framesToEmit: List<ShortArray>,
    val isSpeechActive: Boolean,
    val isSkippingSilence: Boolean,
    val frameRmsDb: Float,
    val skippedMsThisFrame: Long,
    val totalSkippedMs: Long
)

/**
 * Pure-JVM Voice Activity Detector (Silence Skipping processor) for long Field Voice Memos,
 * lectures, and job-site walkthroughs.
 *
 * Keeps a rolling pre-speech lead-in ring so hard consonant onsets are never clipped when speech
 * resumes, and holds open for [SilenceSkipVadConfig.hangoverMs] after speech drops below threshold
 * so trailing syllables and natural pauses remain smooth and intelligible for Whisper.
 */
class SilenceSkipVadProcessor(
    private val config: SilenceSkipVadConfig = SilenceSkipVadConfig()
) {
    private val leadInQueue = ArrayDeque<ShortArray>()
    private var leadInBufferedMs: Long = 0L

    private var speechActive: Boolean = false
    private var silenceHoldRemainingMs: Long = 0L

    var totalSkippedMs: Long = 0L
        private set

    var totalKeptMs: Long = 0L
        private set

    fun processFrame(samples: ShortArray, length: Int = samples.size): VadFrameDecision {
        val count = length.coerceAtMost(samples.size)
        if (count <= 0) {
            return VadFrameDecision(
                framesToEmit = emptyList(),
                isSpeechActive = speechActive,
                isSkippingSilence = !speechActive,
                frameRmsDb = -96f,
                skippedMsThisFrame = 0L,
                totalSkippedMs = totalSkippedMs
            )
        }

        val frameDurationMs = ((count.toLong() * 1_000L) / config.sampleRateHz.toLong()).coerceAtLeast(1L)
        val rmsDb = computeRmsDb(samples, count)
        val isAboveThreshold = rmsDb >= config.silenceThresholdDb

        if (isAboveThreshold) {
            val framesOut = ArrayList<ShortArray>(leadInQueue.size + 1)
            if (!speechActive && leadInQueue.isNotEmpty()) {
                while (leadInQueue.isNotEmpty()) {
                    val preFrame = leadInQueue.removeFirst()
                    val preMs = ((preFrame.size.toLong() * 1_000L) / config.sampleRateHz.toLong()).coerceAtLeast(1L)
                    // Lead-in frames were previously held back; reclaim them from skipped time.
                    totalSkippedMs = (totalSkippedMs - preMs).coerceAtLeast(0L)
                    totalKeptMs += preMs
                    framesOut.add(preFrame)
                }
                leadInBufferedMs = 0L
            }
            speechActive = true
            silenceHoldRemainingMs = config.hangoverMs
            framesOut.add(samples.copyOf(count))
            totalKeptMs += frameDurationMs

            return VadFrameDecision(
                framesToEmit = framesOut,
                isSpeechActive = true,
                isSkippingSilence = false,
                frameRmsDb = rmsDb,
                skippedMsThisFrame = 0L,
                totalSkippedMs = totalSkippedMs
            )
        }

        // Below threshold: stay open during hangover tail so word endings are preserved.
        if (speechActive && silenceHoldRemainingMs > 0L) {
            silenceHoldRemainingMs = (silenceHoldRemainingMs - frameDurationMs).coerceAtLeast(0L)
            if (silenceHoldRemainingMs == 0L) {
                speechActive = false
            }
            totalKeptMs += frameDurationMs
            return VadFrameDecision(
                framesToEmit = listOf(samples.copyOf(count)),
                isSpeechActive = true,
                isSkippingSilence = false,
                frameRmsDb = rmsDb,
                skippedMsThisFrame = 0L,
                totalSkippedMs = totalSkippedMs
            )
        }

        // Sustained silence: skip encoding, but keep the latest pre-speech lead-in frames.
        speechActive = false
        if (config.preSpeechLeadInMs > 0L) {
            leadInQueue.addLast(samples.copyOf(count))
            leadInBufferedMs += frameDurationMs
            while (leadInBufferedMs > config.preSpeechLeadInMs && leadInQueue.size > 1) {
                val dropped = leadInQueue.removeFirst()
                val droppedMs = ((dropped.size.toLong() * 1_000L) / config.sampleRateHz.toLong()).coerceAtLeast(1L)
                leadInBufferedMs = (leadInBufferedMs - droppedMs).coerceAtLeast(0L)
            }
        }

        totalSkippedMs += frameDurationMs
        return VadFrameDecision(
            framesToEmit = emptyList(),
            isSpeechActive = false,
            isSkippingSilence = true,
            frameRmsDb = rmsDb,
            skippedMsThisFrame = frameDurationMs,
            totalSkippedMs = totalSkippedMs
        )
    }

    fun reset() {
        leadInQueue.clear()
        leadInBufferedMs = 0L
        speechActive = false
        silenceHoldRemainingMs = 0L
        totalSkippedMs = 0L
        totalKeptMs = 0L
    }

    companion object {
        fun computeRmsDb(samples: ShortArray, length: Int = samples.size): Float {
            val count = length.coerceAtMost(samples.size)
            if (count <= 0) return -96f
            var sumSq = 0.0
            for (i in 0 until count) {
                val norm = samples[i].toDouble() / 32768.0
                sumSq += norm * norm
            }
            val rms = sqrt(sumSq / count.toDouble())
            return if (rms <= 1e-6) -96f else (20.0 * log10(rms)).toFloat().coerceIn(-96f, 0f)
        }
    }
}
