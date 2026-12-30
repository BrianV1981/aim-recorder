package com.aim.recorder.dsp

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class CallMasteringConfig(
    val sampleRateHz: Int = 32_000,
    val targetSpeechRmsDb: Float = -18f,
    val minGainDb: Float = 0f,
    val maxGainDb: Float = 36f,
    val maxSilenceOutputDb: Float = -66f,
    val minSilenceDuckDb: Float = 10f,
    val macroWindowRadiusMs: Int = 800,
    val speechDilateRadiusMs: Int = 360,
    val peakLookaheadMs: Int = 120,
    val gainSmoothRadiusMs: Int = 240,
    val limiterThreshold: Float = 0.72f,
    val limiterCeiling: Float = 0.89f
)

data class CallMasteringReport(
    val frameCount: Int,
    val totalSamples: Long,
    val measuredNoiseFloorDb: Float,
    val measuredSpeechRmsDb: Float,
    val appliedMeanSpeechGainDb: Float,
    val appliedMaxGainDb: Float,
    val outputSpeechRmsDb: Float,
    val outputPeakDb: Float
)

/**
 * Pure-JVM Two-Pass Post-Hangup Call Audio Masterer (-18 LUFS Lookahead Broadcast Leveler).
 *
 * Designed for Cellular and VoIP call recordings where audio is finalized on hangup:
 * - Stage 1 (Live Call): Clean linear capture (80 Hz HPF + safety ceiling, zero live gain riding)
 *   streams raw PCM-16 little-endian audio to a crash-safe disk spool.
 * - Stage 2 (Pass 1 Analysis): Scans 20 ms frame RMS & peak across the entire completed call to
 *   auto-calibrate this call's exact hardware noise floor (P10) and active speech envelope —
 *   eliminating fixed noise-gate thresholds that can slice through quiet handset speech.
 * - Stage 3 (Pass 2 Mastering): Solves a zero-phase, bidirectional lookahead gain curve
 *   (speech-only macro turn balancer + 360 ms pre-word lookahead/hangover + 120 ms peak lookahead
 *   + C1 moving-average smoothing + tanh true-peak soft limiter) and streams mastered PCM-16
 *   chunks directly into the hardware encoder in O(1) PCM memory.
 */
object TwoPassCallMasterer {

    private const val FRAME_DURATION_MS = 20
    private const val SILENCE_FLOOR_DB = -96.0f
    private const val PCM16_INV_SCALE = 1.0 / 32768.0
    private const val SPEECH_VOWEL_CREST_OFFSET_DB = 2.5
    private val LN10_OVER_20 = ln(10.0) / 20.0

    /**
     * Appends [count] PCM-16 samples in little-endian byte order to [out], reusing [scratchBytes]
     * when large enough to avoid per-frame allocations in the real-time capture loop.
     */
    fun writePcm16LeChunk(
        out: OutputStream,
        samples: ShortArray,
        count: Int,
        scratchBytes: ByteArray = ByteArray(0)
    ): ByteArray {
        val n = count.coerceIn(0, samples.size)
        if (n == 0) return scratchBytes
        val byteLen = n * 2
        val buf = if (scratchBytes.size >= byteLen) scratchBytes else ByteArray(byteLen)
        for (i in 0 until n) {
            val v = samples[i].toInt()
            buf[i * 2] = (v and 0xFF).toByte()
            buf[i * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
        }
        out.write(buf, 0, byteLen)
        return buf
    }

    /**
     * Streams a raw PCM-16 little-endian spool file directly without gain adjustment
     * (used when the Operator explicitly disables AGC/mastering in Settings).
     */
    fun streamRawSpoolPassthrough(
        rawPcm16LeFile: File,
        frameSamples: Int = 640,
        onChunk: (samples: ShortArray, count: Int) -> Unit
    ): Long {
        if (!rawPcm16LeFile.exists() || rawPcm16LeFile.length() < 2L) return 0L
        val chunkSamples = frameSamples.coerceAtLeast(160)
        val byteBuf = ByteArray(chunkSamples * 2)
        val shortBuf = ShortArray(chunkSamples)
        var totalSamples = 0L

        BufferedInputStream(FileInputStream(rawPcm16LeFile), 65_536).use { input ->
            while (true) {
                val bytesRead = readFullyAligned(input, byteBuf)
                if (bytesRead <= 0) break
                val sampleCount = bytesRead / 2
                decodeLittleEndianShorts(byteBuf, sampleCount, shortBuf)
                onChunk(shortBuf, sampleCount)
                totalSamples += sampleCount.toLong()
            }
        }
        return totalSamples
    }

    /**
     * Masters an in-memory PCM-16 array in place using the exact two-pass lookahead engine.
     */
    fun masterPcm16InPlace(
        samples: ShortArray,
        length: Int = samples.size,
        config: CallMasteringConfig = CallMasteringConfig()
    ): CallMasteringReport {
        val total = length.coerceIn(0, samples.size)
        if (total == 0) {
            return emptyReport()
        }

        val frameLen = frameSampleCount(config.sampleRateHz)
        val nFrames = (total + frameLen - 1) / frameLen
        val frameRmsDb = FloatArray(nFrames)
        val framePeakDb = FloatArray(nFrames)

        for (f in 0 until nFrames) {
            val s0 = f * frameLen
            val s1 = minOf(total, s0 + frameLen)
            val cnt = s1 - s0
            var sumSq = 0.0
            var peak = 0.0
            for (i in s0 until s1) {
                val x = (samples[i].toDouble() * PCM16_INV_SCALE).coerceIn(-1.0, 1.0)
                val ax = abs(x)
                if (ax > peak) peak = ax
                sumSq += x * x
            }
            frameRmsDb[f] = linearToDb(sqrt(sumSq / cnt.coerceAtLeast(1)))
            framePeakDb[f] = linearToDb(peak)
        }

        val solved = solveGainPlan(frameRmsDb, framePeakDb, config)
        val limiter = SoftClipLimiter(
            threshold = config.limiterThreshold,
            ceiling = config.limiterCeiling
        )

        var speechOutSumSq = 0.0
        var speechOutSamples = 0L
        var globalOutPeak = 0.0

        for (f in 0 until nFrames) {
            val s0 = f * frameLen
            val s1 = minOf(total, s0 + frameLen)
            val cnt = s1 - s0
            val g0Lin = dbToLinear(solved.frameGainDb[f].toDouble())
            val g1Lin = dbToLinear(solved.frameGainDb[minOf(nFrames - 1, f + 1)].toDouble())
            val invCnt = 1.0 / cnt.coerceAtLeast(1).toDouble()
            val isSpeechFrame = solved.isSpeech[f]

            for (i in s0 until s1) {
                val frac = (i - s0).toDouble() * invCnt
                val g = g0Lin + frac * (g1Lin - g0Lin)
                val rawFloat = (samples[i].toDouble() * PCM16_INV_SCALE * g).toFloat()
                val shaped = limiter.processSample(rawFloat).coerceIn(-1.0f, 1.0f)
                val absOut = abs(shaped.toDouble())
                if (absOut > globalOutPeak) globalOutPeak = absOut
                if (isSpeechFrame) {
                    speechOutSumSq += absOut * absOut
                    speechOutSamples += 1L
                }
                samples[i] = floatToPcm16(shaped)
            }
        }

        val outSpeechDb = if (speechOutSamples > 0L) {
            linearToDb(sqrt(speechOutSumSq / speechOutSamples.toDouble()))
        } else {
            SILENCE_FLOOR_DB
        }

        return CallMasteringReport(
            frameCount = nFrames,
            totalSamples = total.toLong(),
            measuredNoiseFloorDb = solved.noiseFloorDb,
            measuredSpeechRmsDb = solved.globalSpeechRmsDb,
            appliedMeanSpeechGainDb = solved.meanSpeechGainDb,
            appliedMaxGainDb = solved.maxAppliedGainDb,
            outputSpeechRmsDb = outSpeechDb,
            outputPeakDb = linearToDb(globalOutPeak)
        )
    }

    /**
     * Streams two passes over [rawPcm16LeFile] with O(1) PCM buffer memory (~24 KB of envelope
     * floats per minute of call audio) and delivers mastered PCM-16 chunks to [onMasteredChunk].
     */
    fun masterSpoolFile(
        rawPcm16LeFile: File,
        config: CallMasteringConfig = CallMasteringConfig(),
        onMasteredChunk: (samples: ShortArray, count: Int) -> Unit
    ): CallMasteringReport {
        if (!rawPcm16LeFile.exists() || rawPcm16LeFile.length() < 2L) {
            return emptyReport()
        }

        val frameLen = frameSampleCount(config.sampleRateHz)
        val totalSamplesExpected = (rawPcm16LeFile.length() / 2L).coerceAtLeast(1L)
        val initialCapacity = ((totalSamplesExpected + frameLen - 1L) / frameLen).toInt().coerceIn(16, 1_000_000)

        var rmsList = FloatArray(initialCapacity)
        var peakList = FloatArray(initialCapacity)
        var nFrames = 0
        var pass1Samples = 0L

        val byteBuf = ByteArray(frameLen * 2)
        val shortBuf = ShortArray(frameLen)

        // PASS 1: Stream 20 ms frames to measure call-wide RMS & peak distributions
        BufferedInputStream(FileInputStream(rawPcm16LeFile), 65_536).use { input ->
            while (true) {
                val bytesRead = readFullyAligned(input, byteBuf)
                if (bytesRead <= 0) break
                val cnt = bytesRead / 2
                decodeLittleEndianShorts(byteBuf, cnt, shortBuf)

                var sumSq = 0.0
                var peak = 0.0
                for (i in 0 until cnt) {
                    val x = (shortBuf[i].toDouble() * PCM16_INV_SCALE).coerceIn(-1.0, 1.0)
                    val ax = abs(x)
                    if (ax > peak) peak = ax
                    sumSq += x * x
                }

                if (nFrames >= rmsList.size) {
                    val nextCap = rmsList.size * 2
                    rmsList = rmsList.copyOf(nextCap)
                    peakList = peakList.copyOf(nextCap)
                }
                rmsList[nFrames] = linearToDb(sqrt(sumSq / cnt.coerceAtLeast(1)))
                peakList[nFrames] = linearToDb(peak)
                nFrames += 1
                pass1Samples += cnt.toLong()
            }
        }

        if (nFrames == 0 || pass1Samples == 0L) {
            return emptyReport()
        }

        val frameRmsDb = if (nFrames == rmsList.size) rmsList else rmsList.copyOf(nFrames)
        val framePeakDb = if (nFrames == peakList.size) peakList else peakList.copyOf(nFrames)
        val solved = solveGainPlan(frameRmsDb, framePeakDb, config)

        val limiter = SoftClipLimiter(
            threshold = config.limiterThreshold,
            ceiling = config.limiterCeiling
        )

        var speechOutSumSq = 0.0
        var speechOutSamples = 0L
        var globalOutPeak = 0.0
        var pass2Samples = 0L
        var frameIdx = 0

        // PASS 2: Stream spool a second time, apply lookahead C1 gain curve + soft limiter, emit chunks
        BufferedInputStream(FileInputStream(rawPcm16LeFile), 65_536).use { input ->
            while (true) {
                val bytesRead = readFullyAligned(input, byteBuf)
                if (bytesRead <= 0) break
                val cnt = bytesRead / 2
                decodeLittleEndianShorts(byteBuf, cnt, shortBuf)

                val clampedIdx = frameIdx.coerceIn(0, nFrames - 1)
                val nextIdx = minOf(nFrames - 1, clampedIdx + 1)
                val g0Lin = dbToLinear(solved.frameGainDb[clampedIdx].toDouble())
                val g1Lin = dbToLinear(solved.frameGainDb[nextIdx].toDouble())
                val invCnt = 1.0 / cnt.coerceAtLeast(1).toDouble()
                val isSpeechFrame = solved.isSpeech[clampedIdx]

                for (i in 0 until cnt) {
                    val frac = i.toDouble() * invCnt
                    val g = g0Lin + frac * (g1Lin - g0Lin)
                    val rawFloat = (shortBuf[i].toDouble() * PCM16_INV_SCALE * g).toFloat()
                    val shaped = limiter.processSample(rawFloat).coerceIn(-1.0f, 1.0f)
                    val absOut = abs(shaped.toDouble())
                    if (absOut > globalOutPeak) globalOutPeak = absOut
                    if (isSpeechFrame) {
                        speechOutSumSq += absOut * absOut
                        speechOutSamples += 1L
                    }
                    shortBuf[i] = floatToPcm16(shaped)
                }

                onMasteredChunk(shortBuf, cnt)
                pass2Samples += cnt.toLong()
                frameIdx += 1
            }
        }

        val outSpeechDb = if (speechOutSamples > 0L) {
            linearToDb(sqrt(speechOutSumSq / speechOutSamples.toDouble()))
        } else {
            SILENCE_FLOOR_DB
        }

        return CallMasteringReport(
            frameCount = nFrames,
            totalSamples = pass2Samples,
            measuredNoiseFloorDb = solved.noiseFloorDb,
            measuredSpeechRmsDb = solved.globalSpeechRmsDb,
            appliedMeanSpeechGainDb = solved.meanSpeechGainDb,
            appliedMaxGainDb = solved.maxAppliedGainDb,
            outputSpeechRmsDb = outSpeechDb,
            outputPeakDb = linearToDb(globalOutPeak)
        )
    }

    private class SolvedGainPlan(
        val frameGainDb: FloatArray,
        val isSpeech: BooleanArray,
        val noiseFloorDb: Float,
        val globalSpeechRmsDb: Float,
        val meanSpeechGainDb: Float,
        val maxAppliedGainDb: Float
    )

    private fun solveGainPlan(
        frameRmsDb: FloatArray,
        framePeakDb: FloatArray,
        config: CallMasteringConfig
    ): SolvedGainPlan {
        val nFrames = frameRmsDb.size
        val minGain = config.minGainDb.toDouble()
        val maxGain = maxOf(minGain, config.maxGainDb.toDouble())
        val targetDb = config.targetSpeechRmsDb.toDouble()

        val validCount = frameRmsDb.count { it > -95.0f }
        if (validCount == 0) {
            return SolvedGainPlan(
                frameGainDb = FloatArray(nFrames) { minGain.toFloat() },
                isSpeech = BooleanArray(nFrames),
                noiseFloorDb = SILENCE_FLOOR_DB,
                globalSpeechRmsDb = SILENCE_FLOOR_DB,
                meanSpeechGainDb = minGain.toFloat(),
                maxAppliedGainDb = minGain.toFloat()
            )
        }

        val sortedValid = FloatArray(validCount)
        var vi = 0
        for (d in frameRmsDb) {
            if (d > -95.0f) {
                sortedValid[vi++] = d
            }
        }
        sortedValid.sort()

        val p10Db = sortedValid[((0.10 * (validCount - 1)).toInt()).coerceIn(0, validCount - 1)].toDouble()
        val p85Db = sortedValid[((0.85 * (validCount - 1)).toInt()).coerceIn(0, validCount - 1)].toDouble()

        if (p85Db < -73.0) {
            // Entire recording is hardware thermal silence; cap resting gain below audible hiss
            val safeSilenceGain = minOf(12.0, config.maxSilenceOutputDb.toDouble() - p10Db)
                .coerceIn(minGain, maxGain)
                .toFloat()
            return SolvedGainPlan(
                frameGainDb = FloatArray(nFrames) { safeSilenceGain },
                isSpeech = BooleanArray(nFrames),
                noiseFloorDb = p10Db.toFloat(),
                globalSpeechRmsDb = p85Db.toFloat(),
                meanSpeechGainDb = safeSilenceGain,
                maxAppliedGainDb = safeSilenceGain
            )
        }

        val noiseFloorDb = if ((p85Db - p10Db) < 8.0) {
            // Continuous speech/tone with virtually no silent gaps
            minOf(p10Db - 12.0, -76.0)
        } else {
            minOf(p10Db, -45.0)
        }

        var speechGateDb = maxOf(-74.0, noiseFloorDb + 6.0)
        val isSpeech = BooleanArray(nFrames)
        var speechCount = 0
        var speechDbSum = 0.0
        for (f in 0 until nFrames) {
            if (frameRmsDb[f].toDouble() >= speechGateDb) {
                isSpeech[f] = true
                speechCount += 1
                speechDbSum += frameRmsDb[f].toDouble()
            }
        }

        if (speechCount == 0) {
            speechGateDb = maxOf(-75.0, p85Db - 6.0)
            for (f in 0 until nFrames) {
                if (frameRmsDb[f].toDouble() >= speechGateDb) {
                    isSpeech[f] = true
                    speechCount += 1
                    speechDbSum += frameRmsDb[f].toDouble()
                }
            }
        }

        val globalSpeechDb = if (speechCount > 0) {
            speechDbSum / speechCount.toDouble()
        } else {
            p85Db
        }

        // O(N) prefix sums of active speech dB & count for bidirectional turn-level balancing
        val macroRadius = (config.macroWindowRadiusMs / FRAME_DURATION_MS).coerceAtLeast(1)
        val prefSpeechDb = DoubleArray(nFrames + 1)
        val prefSpeechCnt = IntArray(nFrames + 1)
        for (f in 0 until nFrames) {
            val sp = isSpeech[f]
            prefSpeechDb[f + 1] = prefSpeechDb[f] + if (sp) (frameRmsDb[f].toDouble() + SPEECH_VOWEL_CREST_OFFSET_DB) else 0.0
            prefSpeechCnt[f + 1] = prefSpeechCnt[f] + if (sp) 1 else 0
        }

        val localSpeechDb = DoubleArray(nFrames)
        var lastValidSpeechDb = globalSpeechDb + SPEECH_VOWEL_CREST_OFFSET_DB
        for (f in 0 until nFrames) {
            val lo = maxOf(0, f - macroRadius)
            val hi = minOf(nFrames, f + macroRadius + 1)
            val cnt = prefSpeechCnt[hi] - prefSpeechCnt[lo]
            if (cnt >= 3) {
                lastValidSpeechDb = (prefSpeechDb[hi] - prefSpeechDb[lo]) / cnt.toDouble()
            }
            localSpeechDb[f] = lastValidSpeechDb
        }

        var nextValidSpeechDb = lastValidSpeechDb
        for (f in (nFrames - 1) downTo 0) {
            val lo = maxOf(0, f - macroRadius)
            val hi = minOf(nFrames, f + macroRadius + 1)
            if ((prefSpeechCnt[hi] - prefSpeechCnt[lo]) >= 3) {
                nextValidSpeechDb = localSpeechDb[f]
            } else if (prefSpeechCnt[hi] == 0) {
                localSpeechDb[f] = nextValidSpeechDb
            }
        }

        // Bidirectional speech-presence dilation (pre-word lookahead + post-word hangover)
        val dilateRadius = (config.speechDilateRadiusMs / FRAME_DURATION_MS).coerceAtLeast(1)
        val ceilingPreLimiterDb = linearToDb((config.limiterCeiling - 0.02f).coerceAtLeast(0.5f).toDouble()).toDouble()
        val peakLookaheadFrames = (config.peakLookaheadMs / FRAME_DURATION_MS).coerceAtLeast(1)
        val maxAllowedSilenceGain = maxOf(minGain, config.maxSilenceOutputDb.toDouble() - noiseFloorDb)
        val minSilenceDuck = config.minSilenceDuckDb.toDouble().coerceAtLeast(0.0)

        val rawGainDb = DoubleArray(nFrames)
        for (f in 0 until nFrames) {
            var desired = (targetDb - localSpeechDb[f]).coerceIn(minGain, maxGain)
            val dLo = maxOf(0, f - dilateRadius)
            val dHi = minOf(nFrames, f + dilateRadius + 1)
            val speechActiveNear = (prefSpeechCnt[dHi] - prefSpeechCnt[dLo]) > 0
            if (!speechActiveNear) {
                val ducked = maxOf(minGain, desired - minSilenceDuck)
                desired = minOf(ducked, maxAllowedSilenceGain)
            }

            // Forward peak lookahead prevents transient overshoot on sudden loud near-end bursts
            val pLo = maxOf(0, f - 1)
            val pHi = minOf(nFrames, f + peakLookaheadFrames + 1)
            var localMaxPeakDb = SILENCE_FLOOR_DB.toDouble()
            for (k in pLo until pHi) {
                val pk = framePeakDb[k].toDouble()
                if (pk > localMaxPeakDb) localMaxPeakDb = pk
            }
            val safePeakGain = maxOf(minGain, ceilingPreLimiterDb - localMaxPeakDb + 2.5)
            rawGainDb[f] = minOf(desired, safePeakGain)
        }

        // Zero-phase bidirectional moving-average filter for C1-smooth gain trajectory
        val smoothRadius = (config.gainSmoothRadiusMs / FRAME_DURATION_MS).coerceAtLeast(1)
        val prefGain = DoubleArray(nFrames + 1)
        for (f in 0 until nFrames) {
            prefGain[f + 1] = prefGain[f] + rawGainDb[f]
        }

        val frameGainDb = FloatArray(nFrames)
        var appliedSpeechGainSum = 0.0
        var appliedSpeechGainCount = 0
        var maxAppliedGain = minGain.toFloat()

        for (f in 0 until nFrames) {
            val lo = maxOf(0, f - smoothRadius)
            val hi = minOf(nFrames, f + smoothRadius + 1)
            val g = ((prefGain[hi] - prefGain[lo]) / (hi - lo).toDouble()).toFloat()
            frameGainDb[f] = g
            if (g > maxAppliedGain) maxAppliedGain = g
            if (isSpeech[f]) {
                appliedSpeechGainSum += g.toDouble()
                appliedSpeechGainCount += 1
            }
        }

        val meanSpeechGain = if (appliedSpeechGainCount > 0) {
            (appliedSpeechGainSum / appliedSpeechGainCount.toDouble()).toFloat()
        } else {
            (prefGain[nFrames] / nFrames.toDouble()).toFloat()
        }

        return SolvedGainPlan(
            frameGainDb = frameGainDb,
            isSpeech = isSpeech,
            noiseFloorDb = noiseFloorDb.toFloat(),
            globalSpeechRmsDb = globalSpeechDb.toFloat(),
            meanSpeechGainDb = meanSpeechGain,
            maxAppliedGainDb = maxAppliedGain
        )
    }

    private fun frameSampleCount(sampleRateHz: Int): Int {
        return ((sampleRateHz * FRAME_DURATION_MS) / 1_000).coerceAtLeast(160)
    }

    private fun readFullyAligned(input: BufferedInputStream, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) break
            offset += read
        }
        return offset - (offset % 2)
    }

    private fun decodeLittleEndianShorts(bytes: ByteArray, sampleCount: Int, outShorts: ShortArray) {
        for (i in 0 until sampleCount) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt()
            outShorts[i] = ((hi shl 8) or lo).toShort()
        }
    }

    private fun dbToLinear(db: Double): Double = exp(db * LN10_OVER_20)

    private fun linearToDb(linear: Double): Float {
        if (linear <= 1e-5) return SILENCE_FLOOR_DB
        return (20.0 * log10(linear)).toFloat().coerceAtLeast(SILENCE_FLOOR_DB)
    }

    private fun floatToPcm16(sample: Float): Short {
        if (!sample.isFinite()) return 0
        val scaled = (sample.coerceIn(-1.0f, 1.0f) * 32767.0f).roundToInt()
        return scaled.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }

    private fun emptyReport(): CallMasteringReport {
        return CallMasteringReport(
            frameCount = 0,
            totalSamples = 0L,
            measuredNoiseFloorDb = SILENCE_FLOOR_DB,
            measuredSpeechRmsDb = SILENCE_FLOOR_DB,
            appliedMeanSpeechGainDb = 0f,
            appliedMaxGainDb = 0f,
            outputSpeechRmsDb = SILENCE_FLOOR_DB,
            outputPeakDb = SILENCE_FLOOR_DB
        )
    }
}
