package com.aim.recorder.dsp

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class CallMasteringConfig(
    val sampleRateHz: Int = 32_000,
    val targetSpeechRmsDb: Float = -19.5f,
    val minGainDb: Float = -6f,
    val maxGainDb: Float = 46f,
    val maxNoiseFloorBoostedDb: Float = -34f,
    val maxSilenceOutputDb: Float = -66f,
    val minSilenceDuckDb: Float = 10f,
    val macroWindowRadiusMs: Int = 700,
    val speechDilateRadiusMs: Int = 320,
    val peakLookaheadMs: Int = 120,
    val gainSmoothRadiusMs: Int = 200,
    val enableSpectralTiltEq: Boolean = true,
    val maxSpectralShelfDb: Float = 4.0f,
    val enableWienerDenoise: Boolean = true,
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
 * Pure-JVM 4-Stage Post-Hangup Broadcast Call Audio Masterer:
 *
 * 1) Pass 1 — ITU-R BS.1770 K-Weighted Loudness & Spectral Tilt Sidechain:
 *    Streams 20 ms frames to measure human-ear K-weighted loudness (+4 dB >1.5 kHz + 100 Hz RLB),
 *    2.2 kHz vs 210 Hz spectral tilt, and P10 hardware noise floor in O(1) PCM memory.
 * 2) Bilateral Turn Leveler & SNR Noise-Floor Guardrail:
 *    1D Gaussian bilateral speech filter (sigma = 7 dB) keeps gain flat inside sentences while
 *    cleanly separating loud speakerphone turns from quiet room-distance turns, unlocking up to
 *    +46..48 dB lift in quiet rooms while auto-clamping boost on loud job-site/engine floors.
 * 3) Per-Turn Dynamic Spectral Tilt High-Shelf (1.65 kHz, -4..+4 dB):
 *    Tames harsh speakerphone upper-mid glare on bright turns while adding crisp vocal consonant
 *    presence on warm/distant room turns.
 * 4) Streaming O(1) Minimum-Statistics Wiener Spectral Denoiser + 0.89 True-Peak Limiter:
 *    Strips broadband white thermal fuzz (-16 dB) + >6.8 kHz ultrasonic hiss before AAC encoding.
 */
object TwoPassCallMasterer {

    private const val FRAME_DURATION_MS = 20
    private const val SILENCE_FLOOR_DB = -96.0f
    private const val PCM16_INV_SCALE = 1.0 / 32768.0
    private const val VOWEL_CREST_OFFSET_DB = 2.0
    private const val TARGET_VOCAL_TILT_DB = 1.5
    private const val BILATERAL_SIGMA_DB = 7.0
    private const val SHELF_STEP_DB = 0.25
    private const val SHELF_MAX_STEPS = 18 // -4.5 dB .. +4.5 dB
    private val LN10_OVER_20 = ln(10.0) / 20.0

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

    fun masterPcm16InPlace(
        samples: ShortArray,
        length: Int = samples.size,
        config: CallMasteringConfig = CallMasteringConfig()
    ): CallMasteringReport {
        val total = length.coerceIn(0, samples.size)
        if (total == 0) return emptyReport()

        val sr = config.sampleRateHz.coerceAtLeast(8_000)
        val frameLen = frameSampleCount(sr)
        val nFrames = (total + frameLen - 1) / frameLen

        val frameRmsDb = FloatArray(nFrames)
        val frameKwDb = FloatArray(nFrames)
        val frameTiltDb = FloatArray(nFrames)
        val framePeakDb = FloatArray(nFrames)

        val sidechain = Pass1SidechainFilters(sr)
        for (f in 0 until nFrames) {
            val s0 = f * frameLen
            val s1 = minOf(total, s0 + frameLen)
            sidechain.analyzeShorts(samples, s0, s1 - s0, f, frameRmsDb, frameKwDb, frameTiltDb, framePeakDb)
        }

        val plan = solveBroadcastPlan(frameRmsDb, frameKwDb, frameTiltDb, framePeakDb, config)
        val pass2 = Pass2StreamingChain(sr, config, plan, frameLen)

        var writePos = 0
        for (f in 0 until nFrames) {
            val s0 = f * frameLen
            val s1 = minOf(total, s0 + frameLen)
            pass2.processFrame(samples, s0, s1 - s0, f) { outShorts, outCnt ->
                System.arraycopy(outShorts, 0, samples, writePos, outCnt)
                writePos += outCnt
            }
        }
        pass2.finish { outShorts, outCnt ->
            val safeCnt = minOf(outCnt, total - writePos)
            if (safeCnt > 0) {
                System.arraycopy(outShorts, 0, samples, writePos, safeCnt)
                writePos += safeCnt
            }
        }

        return pass2.buildReport(nFrames, writePos.toLong())
    }

    fun masterSpoolFile(
        rawPcm16LeFile: File,
        config: CallMasteringConfig = CallMasteringConfig(),
        onMasteredChunk: (samples: ShortArray, count: Int) -> Unit
    ): CallMasteringReport {
        if (!rawPcm16LeFile.exists() || rawPcm16LeFile.length() < 2L) {
            return emptyReport()
        }

        val sr = config.sampleRateHz.coerceAtLeast(8_000)
        val frameLen = frameSampleCount(sr)
        val totalSamplesExpected = (rawPcm16LeFile.length() / 2L).coerceAtLeast(1L)
        val initialCap = ((totalSamplesExpected + frameLen - 1L) / frameLen).toInt().coerceIn(16, 1_000_000)

        var rmsList = FloatArray(initialCap)
        var kwList = FloatArray(initialCap)
        var tiltList = FloatArray(initialCap)
        var peakList = FloatArray(initialCap)
        var nFrames = 0
        var pass1Samples = 0L

        val byteBuf = ByteArray(frameLen * 2)
        val shortBuf = ShortArray(frameLen)
        val sidechain = Pass1SidechainFilters(sr)

        // PASS 1: Measure K-weighted loudness, spectral tilt, raw RMS, and peak per 20 ms frame
        BufferedInputStream(FileInputStream(rawPcm16LeFile), 65_536).use { input ->
            while (true) {
                val bytesRead = readFullyAligned(input, byteBuf)
                if (bytesRead <= 0) break
                val cnt = bytesRead / 2
                decodeLittleEndianShorts(byteBuf, cnt, shortBuf)

                if (nFrames >= rmsList.size) {
                    val nextCap = rmsList.size * 2
                    rmsList = rmsList.copyOf(nextCap)
                    kwList = kwList.copyOf(nextCap)
                    tiltList = tiltList.copyOf(nextCap)
                    peakList = peakList.copyOf(nextCap)
                }
                sidechain.analyzeShorts(shortBuf, 0, cnt, nFrames, rmsList, kwList, tiltList, peakList)
                nFrames += 1
                pass1Samples += cnt.toLong()
            }
        }

        if (nFrames == 0 || pass1Samples == 0L) {
            return emptyReport()
        }

        val frameRmsDb = if (nFrames == rmsList.size) rmsList else rmsList.copyOf(nFrames)
        val frameKwDb = if (nFrames == kwList.size) kwList else kwList.copyOf(nFrames)
        val frameTiltDb = if (nFrames == tiltList.size) tiltList else tiltList.copyOf(nFrames)
        val framePeakDb = if (nFrames == peakList.size) peakList else peakList.copyOf(nFrames)

        val plan = solveBroadcastPlan(frameRmsDb, frameKwDb, frameTiltDb, framePeakDb, config)
        val pass2 = Pass2StreamingChain(sr, config, plan, frameLen)

        var emittedSamples = 0L
        var frameIdx = 0

        // PASS 2: Stream broadband bilateral gain + dynamic spectral tilt shelf + O(1) Wiener denoiser + soft limiter
        BufferedInputStream(FileInputStream(rawPcm16LeFile), 65_536).use { input ->
            while (true) {
                val bytesRead = readFullyAligned(input, byteBuf)
                if (bytesRead <= 0) break
                val cnt = bytesRead / 2
                decodeLittleEndianShorts(byteBuf, cnt, shortBuf)

                pass2.processFrame(shortBuf, 0, cnt, frameIdx.coerceAtMost(nFrames - 1)) { outShorts, outCnt ->
                    onMasteredChunk(outShorts, outCnt)
                    emittedSamples += outCnt.toLong()
                }
                frameIdx += 1
            }
        }
        pass2.finish { outShorts, outCnt ->
            onMasteredChunk(outShorts, outCnt)
            emittedSamples += outCnt.toLong()
        }

        return pass2.buildReport(nFrames, emittedSamples)
    }

    private class BroadcastPlan(
        val frameGainDb: FloatArray,
        val frameShelfDb: FloatArray,
        val isSpeech: BooleanArray,
        val rawNoiseFloorDb: Float,
        val globalSpeechKwDb: Float,
        val meanSpeechGainDb: Float,
        val maxAppliedGainDb: Float
    )

    private class Pass1SidechainFilters(sampleRateHz: Int) {
        // ITU-R BS.1770 K-Weighting cascade: +4.0 dB high-shelf @ 1500 Hz -> 100 Hz RLB high-pass (Q = 0.5)
        private val kwShelf = MasterBiquad.fromCoeffs(MasterBiquad.highShelfCoeffs(sampleRateHz, 1_500.0, 4.0))
        private val kwHp = MasterBiquad.highPass(sampleRateHz, 100.0, q = 0.5)

        // Spectral tilt estimator: 210 Hz chest fundamental vs 2,200 Hz ear-canal/speakerphone presence
        private val bpLow = MasterBiquad.bandPass(sampleRateHz, 210.0, q = 0.9)
        private val bpHigh = MasterBiquad.bandPass(sampleRateHz, 2_200.0, q = 0.8)

        fun analyzeShorts(
            shorts: ShortArray,
            offset: Int,
            count: Int,
            frameIndex: Int,
            outRmsDb: FloatArray,
            outKwDb: FloatArray,
            outTiltDb: FloatArray,
            outPeakDb: FloatArray
        ) {
            val cnt = count.coerceAtLeast(1)
            var sumRmsSq = 0.0
            var sumKwSq = 0.0
            var sumLoSq = 0.0
            var sumHiSq = 0.0
            var peak = 0.0

            val end = offset + count
            for (i in offset until end) {
                val x = (shorts[i].toDouble() * PCM16_INV_SCALE).coerceIn(-1.0, 1.0)
                val ax = abs(x)
                if (ax > peak) peak = ax
                sumRmsSq += x * x

                val kw = kwHp.process(kwShelf.process(x))
                sumKwSq += kw * kw

                val lo = bpLow.process(x)
                val hi = bpHigh.process(x)
                sumLoSq += lo * lo
                sumHiSq += hi * hi
            }

            val invN = 1.0 / cnt.toDouble()
            outRmsDb[frameIndex] = linearToDb(sqrt(sumRmsSq * invN))
            outKwDb[frameIndex] = linearToDb(sqrt(sumKwSq * invN))
            val loDb = linearToDb(sqrt(sumLoSq * invN))
            val hiDb = linearToDb(sqrt(sumHiSq * invN))
            outTiltDb[frameIndex] = (hiDb - loDb).coerceIn(-24f, 24f)
            outPeakDb[frameIndex] = linearToDb(peak)
        }
    }

    private class Pass2StreamingChain(
        sampleRateHz: Int,
        private val config: CallMasteringConfig,
        private val plan: BroadcastPlan,
        frameLen: Int
    ) {
        private val shelfTable: Array<DoubleArray> = Array(SHELF_MAX_STEPS * 2 + 1) { idx ->
            val step = idx - SHELF_MAX_STEPS
            MasterBiquad.highShelfCoeffs(sampleRateHz, 1_650.0, step * SHELF_STEP_DB)
        }
        private val dynShelf = MasterBiquad.fromCoeffs(shelfTable[SHELF_MAX_STEPS])
        private val denoiser: WienerSpectralDenoiser? = if (config.enableWienerDenoise) {
            WienerSpectralDenoiser(sampleRateHz = sampleRateHz)
        } else {
            null
        }
        private val limiter = SoftClipLimiter(
            threshold = config.limiterThreshold,
            ceiling = config.limiterCeiling
        )

        private val floatFrameBuf = FloatArray(frameLen.coerceAtLeast(640))
        private val outShortBuf = ShortArray(frameLen.coerceAtLeast(640))

        private var speechOutSumSq = 0.0
        private var speechOutSamples = 0L
        private var globalOutPeak = 0.0
        private var outSampleCursor = 0L
        private val samplesPerFrame = frameLen.coerceAtLeast(1)

        fun processFrame(
            inShorts: ShortArray,
            offset: Int,
            count: Int,
            frameIdx: Int,
            onEmitShorts: (ShortArray, Int) -> Unit
        ) {
            if (count <= 0) return
            val nFrames = plan.frameGainDb.size
            val clampedF = frameIdx.coerceIn(0, nFrames - 1)
            val nextF = minOf(nFrames - 1, clampedF + 1)

            val g0Lin = dbToLinear(plan.frameGainDb[clampedF].toDouble())
            val g1Lin = dbToLinear(plan.frameGainDb[nextF].toDouble())
            val invCnt = 1.0 / count.toDouble()

            if (config.enableSpectralTiltEq) {
                val qStep = (plan.frameShelfDb[clampedF] / SHELF_STEP_DB.toFloat())
                    .roundToInt()
                    .coerceIn(-SHELF_MAX_STEPS, SHELF_MAX_STEPS)
                dynShelf.setCoeffs(shelfTable[qStep + SHELF_MAX_STEPS])
            }

            val fBuf = if (floatFrameBuf.size >= count) floatFrameBuf else FloatArray(count)
            for (i in 0 until count) {
                val frac = i.toDouble() * invCnt
                val g = g0Lin + frac * (g1Lin - g0Lin)
                var x = inShorts[offset + i].toDouble() * PCM16_INV_SCALE * g
                if (config.enableSpectralTiltEq) {
                    x = dynShelf.process(x)
                }
                fBuf[i] = x.toFloat()
            }

            val activeDenoiser = denoiser
            if (activeDenoiser != null) {
                activeDenoiser.pushSamples(fBuf, 0, count) { denoisedHop, hopLen ->
                    finalizeAndEmitFloats(denoisedHop, hopLen, onEmitShorts)
                }
            } else {
                finalizeAndEmitFloats(fBuf, count, onEmitShorts)
            }
        }

        fun finish(onEmitShorts: (ShortArray, Int) -> Unit) {
            denoiser?.finish { denoisedHop, hopLen ->
                finalizeAndEmitFloats(denoisedHop, hopLen, onEmitShorts)
            }
        }

        private fun finalizeAndEmitFloats(
            floats: FloatArray,
            count: Int,
            onEmitShorts: (ShortArray, Int) -> Unit
        ) {
            if (count <= 0) return
            val sBuf = if (outShortBuf.size >= count) outShortBuf else ShortArray(count)
            val nFrames = plan.isSpeech.size
            for (i in 0 until count) {
                val shaped = limiter.processSample(floats[i]).coerceIn(-1.0f, 1.0f)
                val absOut = abs(shaped.toDouble())
                if (absOut > globalOutPeak) globalOutPeak = absOut
                val outFrame = ((outSampleCursor + i.toLong()) / samplesPerFrame.toLong())
                    .toInt()
                    .coerceIn(0, nFrames - 1)
                if (plan.isSpeech[outFrame]) {
                    speechOutSumSq += absOut * absOut
                    speechOutSamples += 1L
                }
                sBuf[i] = floatToPcm16(shaped)
            }
            outSampleCursor += count.toLong()
            onEmitShorts(sBuf, count)
        }

        fun buildReport(nFrames: Int, totalSamples: Long): CallMasteringReport {
            val outSpeechDb = if (speechOutSamples > 0L) {
                linearToDb(sqrt(speechOutSumSq / speechOutSamples.toDouble()))
            } else {
                SILENCE_FLOOR_DB
            }
            return CallMasteringReport(
                frameCount = nFrames,
                totalSamples = totalSamples,
                measuredNoiseFloorDb = plan.rawNoiseFloorDb,
                measuredSpeechRmsDb = plan.globalSpeechKwDb,
                appliedMeanSpeechGainDb = plan.meanSpeechGainDb,
                appliedMaxGainDb = plan.maxAppliedGainDb,
                outputSpeechRmsDb = outSpeechDb,
                outputPeakDb = linearToDb(globalOutPeak)
            )
        }
    }

    private fun solveBroadcastPlan(
        frameRmsDb: FloatArray,
        frameKwDb: FloatArray,
        frameTiltDb: FloatArray,
        framePeakDb: FloatArray,
        config: CallMasteringConfig
    ): BroadcastPlan {
        val nFrames = frameRmsDb.size
        val minGain = config.minGainDb.toDouble()
        val configuredMaxGain = maxOf(minGain, config.maxGainDb.toDouble())
        val targetKwDb = config.targetSpeechRmsDb.toDouble()

        val validRawCount = frameRmsDb.count { it > -95.0f }
        if (validRawCount == 0) {
            return BroadcastPlan(
                frameGainDb = FloatArray(nFrames) { 0f },
                frameShelfDb = FloatArray(nFrames) { 0f },
                isSpeech = BooleanArray(nFrames),
                rawNoiseFloorDb = SILENCE_FLOOR_DB,
                globalSpeechKwDb = SILENCE_FLOOR_DB,
                meanSpeechGainDb = 0f,
                maxAppliedGainDb = 0f
            )
        }

        val sortedRaw = FloatArray(validRawCount)
        val sortedKw = FloatArray(validRawCount)
        var vi = 0
        for (idx in 0 until nFrames) {
            if (frameRmsDb[idx] > -95.0f) {
                sortedRaw[vi] = frameRmsDb[idx]
                sortedKw[vi] = frameKwDb[idx]
                vi += 1
            }
        }
        sortedRaw.sort()
        sortedKw.sort()

        val p10Idx = ((0.10 * (validRawCount - 1)).toInt()).coerceIn(0, validRawCount - 1)
        val p85Idx = ((0.85 * (validRawCount - 1)).toInt()).coerceIn(0, validRawCount - 1)
        val p10RawDb = sortedRaw[p10Idx].toDouble()
        val p85RawDb = sortedRaw[p85Idx].toDouble()
        val p10KwDb = sortedKw[p10Idx].toDouble()
        val p85KwDb = sortedKw[p85Idx].toDouble()

        if (p85RawDb < -73.0) {
            // Pure hardware thermal silence across entire clip
            val safeSilenceGain = minOf(12.0, config.maxSilenceOutputDb.toDouble() - p10RawDb)
                .coerceIn(0.0, configuredMaxGain)
                .toFloat()
            return BroadcastPlan(
                frameGainDb = FloatArray(nFrames) { safeSilenceGain },
                frameShelfDb = FloatArray(nFrames) { 0f },
                isSpeech = BooleanArray(nFrames),
                rawNoiseFloorDb = p10RawDb.toFloat(),
                globalSpeechKwDb = p85KwDb.toFloat(),
                meanSpeechGainDb = safeSilenceGain,
                maxAppliedGainDb = safeSilenceGain
            )
        }

        val continuousNoGaps = (p85RawDb - p10RawDb) < 8.0
        val rawNoiseFloorDb = if (continuousNoGaps) {
            minOf(p10RawDb - 12.0, -76.0)
        } else {
            minOf(p10RawDb, -42.0)
        }
        val kwNoiseFloorDb = if (continuousNoGaps) {
            minOf(p10KwDb - 12.0, -76.0)
        } else {
            minOf(p10KwDb, -42.0)
        }

        // Dynamic SNR Noise-Floor Guardrail:
        // Unlocks full +46..48 dB lift in quiet rooms (-82 dBFS floor), while automatically clamping
        // max boost next to loud engines/soft-wash pumps (-46 dBFS floor -> max +12 dB) so noise never blasts.
        val snrGuardedMaxGain = if (continuousNoGaps) {
            configuredMaxGain
        } else {
            minOf(
                configuredMaxGain,
                maxOf(12.0, config.maxNoiseFloorBoostedDb.toDouble() - rawNoiseFloorDb)
            )
        }

        var speechGateRawDb = maxOf(-74.0, rawNoiseFloorDb + 5.5)
        var speechGateKwDb = maxOf(-74.0, kwNoiseFloorDb + 5.5)
        val isSpeech = BooleanArray(nFrames)
        var speechCount = 0
        var speechKwSum = 0.0

        for (f in 0 until nFrames) {
            if (frameRmsDb[f].toDouble() >= speechGateRawDb || frameKwDb[f].toDouble() >= speechGateKwDb) {
                isSpeech[f] = true
                speechCount += 1
                speechKwSum += frameKwDb[f].toDouble()
            }
        }
        if (speechCount == 0) {
            speechGateRawDb = maxOf(-75.0, p85RawDb - 6.0)
            speechGateKwDb = maxOf(-75.0, p85KwDb - 6.0)
            for (f in 0 until nFrames) {
                if (frameRmsDb[f].toDouble() >= speechGateRawDb || frameKwDb[f].toDouble() >= speechGateKwDb) {
                    isSpeech[f] = true
                    speechCount += 1
                    speechKwSum += frameKwDb[f].toDouble()
                }
            }
        }

        val globalSpeechKwDb = if (speechCount > 0) speechKwSum / speechCount.toDouble() else p85KwDb

        // Step A: Short 280 ms (+/-7 frames) P70 vowel-crest K-weighted anchor (immune to brief consonant dips)
        val shortRadius = 7
        val anchorKw = DoubleArray(nFrames)
        val anchorTilt = DoubleArray(nFrames)
        val shortScratch = DoubleArray(shortRadius * 2 + 1)
        var lastAnchorKw = globalSpeechKwDb + VOWEL_CREST_OFFSET_DB
        var lastAnchorTilt = TARGET_VOCAL_TILT_DB

        for (f in 0 until nFrames) {
            val lo = maxOf(0, f - shortRadius)
            val hi = minOf(nFrames, f + shortRadius + 1)
            var cnt = 0
            var tiltSum = 0.0
            for (k in lo until hi) {
                if (isSpeech[k]) {
                    shortScratch[cnt++] = frameKwDb[k].toDouble() + VOWEL_CREST_OFFSET_DB
                    tiltSum += frameTiltDb[k].toDouble()
                }
            }
            if (cnt > 0) {
                shortScratch.sort(0, cnt)
                val p70 = ((0.70 * (cnt - 1)).toInt()).coerceIn(0, cnt - 1)
                lastAnchorKw = shortScratch[p70]
                lastAnchorTilt = tiltSum / cnt.toDouble()
            }
            anchorKw[f] = lastAnchorKw
            anchorTilt[f] = lastAnchorTilt
        }

        // Backward-propagate leading non-speech frames to the very first speaker turn's anchor
        var nextKw = lastAnchorKw
        var nextTilt = lastAnchorTilt
        var seenSpeechBackward = false
        for (f in (nFrames - 1) downTo 0) {
            if (isSpeech[f]) {
                nextKw = anchorKw[f]
                nextTilt = anchorTilt[f]
                seenSpeechBackward = true
            } else if (seenSpeechBackward) {
                // Only overwrite leading silence before the first speech frame
                anchorKw[f] = nextKw
                anchorTilt[f] = nextTilt
            }
        }

        // Step B: 1D Edge-Preserving Gaussian Bilateral Turn Filter (+/-700 ms, sigma = 7.0 dB)
        // Locks flat within a single speaker's turn while breaking cleanly across >8 dB speakerphone/room jumps!
        val macroRadius = (config.macroWindowRadiusMs / FRAME_DURATION_MS).coerceAtLeast(4)
        val invTwoSigmaSq = 1.0 / (2.0 * BILATERAL_SIGMA_DB * BILATERAL_SIGMA_DB)
        val turnKwDb = DoubleArray(nFrames)
        val turnTiltDb = DoubleArray(nFrames)

        for (f in 0 until nFrames) {
            val lo = maxOf(0, f - macroRadius)
            val hi = minOf(nFrames, f + macroRadius + 1)
            val refKw = anchorKw[f]
            var wSum = 0.0
            var kwSum = 0.0
            var tlSum = 0.0
            for (k in lo until hi) {
                if (isSpeech[k]) {
                    val diff = anchorKw[k] - refKw
                    val w = exp(-(diff * diff) * invTwoSigmaSq)
                    wSum += w
                    kwSum += w * anchorKw[k]
                    tlSum += w * anchorTilt[k]
                }
            }
            if (wSum > 1e-3) {
                turnKwDb[f] = kwSum / wSum
                turnTiltDb[f] = tlSum / wSum
            } else {
                turnKwDb[f] = refKw
                turnTiltDb[f] = anchorTilt[f]
            }
        }

        // Step C: Bidirectional speech-presence dilation (+/-320 ms), dynamic spectral tilt shelf, & 120 ms peak lookahead
        val prefSpeechCnt = IntArray(nFrames + 1)
        for (f in 0 until nFrames) {
            prefSpeechCnt[f + 1] = prefSpeechCnt[f] + if (isSpeech[f]) 1 else 0
        }

        val dilateRadius = (config.speechDilateRadiusMs / FRAME_DURATION_MS).coerceAtLeast(1)
        val peakLookaheadFrames = (config.peakLookaheadMs / FRAME_DURATION_MS).coerceAtLeast(1)
        val ceilingPreLimiterDb = linearToDb((config.limiterCeiling - 0.02f).coerceAtLeast(0.5f).toDouble()).toDouble()
        val maxAllowedSilenceGain = maxOf(0.0, config.maxSilenceOutputDb.toDouble() - rawNoiseFloorDb)
        val minSilenceDuck = config.minSilenceDuckDb.toDouble().coerceAtLeast(0.0)
        val maxShelf = config.maxSpectralShelfDb.toDouble().coerceIn(0.0, 4.5)

        val rawGainDb = DoubleArray(nFrames)
        val rawShelfDb = DoubleArray(nFrames)

        for (f in 0 until nFrames) {
            val dLo = maxOf(0, f - dilateRadius)
            val dHi = minOf(nFrames, f + dilateRadius + 1)
            val speechActiveNear = (prefSpeechCnt[dHi] - prefSpeechCnt[dLo]) > 0

            var desiredGain = (targetKwDb - turnKwDb[f]).coerceIn(minGain, snrGuardedMaxGain)
            var desiredShelf = if (config.enableSpectralTiltEq) {
                (0.45 * (TARGET_VOCAL_TILT_DB - turnTiltDb[f])).coerceIn(-maxShelf, maxShelf)
            } else {
                0.0
            }

            if (!speechActiveNear) {
                val ducked = maxOf(0.0, desiredGain - minSilenceDuck)
                desiredGain = minOf(ducked, maxAllowedSilenceGain)
                desiredShelf = 0.0
            }

            val pLo = maxOf(0, f - 1)
            val pHi = minOf(nFrames, f + peakLookaheadFrames + 1)
            var localMaxPeakDb = SILENCE_FLOOR_DB.toDouble()
            for (k in pLo until pHi) {
                val pk = framePeakDb[k].toDouble()
                if (pk > localMaxPeakDb) localMaxPeakDb = pk
            }
            val shelfHeadroomGuard = maxOf(0.0, desiredShelf * 0.4)
            val safePeakGain = ceilingPreLimiterDb - localMaxPeakDb + 2.0 - shelfHeadroomGuard
            rawGainDb[f] = minOf(desiredGain, safePeakGain).coerceAtLeast(minGain)
            rawShelfDb[f] = desiredShelf
        }

        // Step D: Zero-phase bidirectional moving-average C1 trajectory smoothing
        val smoothRadius = (config.gainSmoothRadiusMs / FRAME_DURATION_MS).coerceAtLeast(1)
        val frameGainDb = boxSmoothToFloat(rawGainDb, smoothRadius)
        val frameShelfDb = boxSmoothToFloat(rawShelfDb, smoothRadius + 2)

        var appliedSpeechGainSum = 0.0
        var appliedSpeechGainCount = 0
        var maxAppliedGain = minGain.toFloat()
        for (f in 0 until nFrames) {
            val g = frameGainDb[f]
            if (g > maxAppliedGain) maxAppliedGain = g
            if (isSpeech[f]) {
                appliedSpeechGainSum += g.toDouble()
                appliedSpeechGainCount += 1
            }
        }
        val meanSpeechGain = if (appliedSpeechGainCount > 0) {
            (appliedSpeechGainSum / appliedSpeechGainCount.toDouble()).toFloat()
        } else {
            frameGainDb.average().toFloat()
        }

        return BroadcastPlan(
            frameGainDb = frameGainDb,
            frameShelfDb = frameShelfDb,
            isSpeech = isSpeech,
            rawNoiseFloorDb = rawNoiseFloorDb.toFloat(),
            globalSpeechKwDb = globalSpeechKwDb.toFloat(),
            meanSpeechGainDb = meanSpeechGain,
            maxAppliedGainDb = maxAppliedGain
        )
    }

    private fun boxSmoothToFloat(values: DoubleArray, radius: Int): FloatArray {
        val n = values.size
        val pref = DoubleArray(n + 1)
        for (i in 0 until n) {
            pref[i + 1] = pref[i] + values[i]
        }
        return FloatArray(n) { i ->
            val lo = maxOf(0, i - radius)
            val hi = minOf(n, i + radius + 1)
            ((pref[hi] - pref[lo]) / (hi - lo).toDouble()).toFloat()
        }
    }

    private class MasterBiquad(
        private var b0: Double,
        private var b1: Double,
        private var b2: Double,
        private var a1: Double,
        private var a2: Double
    ) {
        private var z1: Double = 0.0
        private var z2: Double = 0.0

        fun setCoeffs(coeffs: DoubleArray) {
            b0 = coeffs[0]
            b1 = coeffs[1]
            b2 = coeffs[2]
            a1 = coeffs[3]
            a2 = coeffs[4]
        }

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        companion object {
            fun fromCoeffs(c: DoubleArray): MasterBiquad = MasterBiquad(c[0], c[1], c[2], c[3], c[4])

            fun highPass(sampleRateHz: Int, cutoffHz: Double, q: Double = 0.7071): MasterBiquad {
                val safeFc = cutoffHz.coerceIn(20.0, sampleRateHz * 0.45)
                val w0 = 2.0 * PI * safeFc / sampleRateHz.toDouble()
                val cw = cos(w0)
                val sw = sin(w0)
                val alpha = sw / (2.0 * q)
                val a0 = 1.0 + alpha
                val b0 = ((1.0 + cw) * 0.5) / a0
                val b1 = -(1.0 + cw) / a0
                val a1 = (-2.0 * cw) / a0
                val a2 = (1.0 - alpha) / a0
                return MasterBiquad(b0, b1, b0, a1, a2)
            }

            fun bandPass(sampleRateHz: Int, centerHz: Double, q: Double = 1.0): MasterBiquad {
                val safeFc = centerHz.coerceIn(40.0, sampleRateHz * 0.45)
                val w0 = 2.0 * PI * safeFc / sampleRateHz.toDouble()
                val cw = cos(w0)
                val sw = sin(w0)
                val alpha = sw / (2.0 * q)
                val a0 = 1.0 + alpha
                val b0 = alpha / a0
                val a1 = (-2.0 * cw) / a0
                val a2 = (1.0 - alpha) / a0
                return MasterBiquad(b0, 0.0, -b0, a1, a2)
            }

            fun highShelfCoeffs(sampleRateHz: Int, shelfHz: Double, gainDb: Double, slope: Double = 1.0): DoubleArray {
                if (abs(gainDb) < 1e-4) {
                    return doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0)
                }
                val safeFc = shelfHz.coerceIn(200.0, sampleRateHz * 0.45)
                val aAmp = 10.0.pow(gainDb / 40.0)
                val w0 = 2.0 * PI * safeFc / sampleRateHz.toDouble()
                val cw = cos(w0)
                val sw = sin(w0)
                val alpha = (sw * 0.5) * sqrt((aAmp + 1.0 / aAmp) * (1.0 / slope - 1.0) + 2.0)
                val twoSqrtAAlpha = 2.0 * sqrt(aAmp) * alpha
                val a0 = (aAmp + 1.0) - (aAmp - 1.0) * cw + twoSqrtAAlpha
                val b0 = (aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cw + twoSqrtAAlpha)) / a0
                val b1 = (-2.0 * aAmp * ((aAmp - 1.0) + (aAmp + 1.0) * cw)) / a0
                val b2 = (aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cw - twoSqrtAAlpha)) / a0
                val a1 = (2.0 * ((aAmp - 1.0) - (aAmp + 1.0) * cw)) / a0
                val a2 = ((aAmp + 1.0) - (aAmp - 1.0) * cw - twoSqrtAAlpha) / a0
                return doubleArrayOf(b0, b1, b2, a1, a2)
            }
        }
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
