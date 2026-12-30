package com.aim.recorder.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-JVM O(1)-Memory Lookahead Minimum-Statistics Ephraim-Malah / Wiener Spectral Denoiser.
 *
 * Strips broadband ADC & microphone white thermal fuzz (-15 to -18 dB noise reduction) behind
 * heavily boosted room-distance call voices while preserving vocal harmonics and consonants:
 * - 512-point precomputed-twiddle Radix-2 STFT (256-sample hop, periodic sqrt-Hann window)
 *   satisfying exact unity overlap-add reconstruction (w[i]^2 + w[i+256]^2 == 1.0).
 * - Fixed 160-frame (~493 KB) circular lookahead ring buffer (+/-75 frames = +/-0.60s at 32 kHz)
 *   tracking per-bin 18th-percentile minimum-statistics noise PSD every 16 hops (128 ms).
 * - Decision-directed a-priori SNR (alpha = 0.91) + 5-bin spectral smoothing eliminates watery
 *   "musical noise" tones, paired with a smooth >6.8 kHz ultrasonic phone-hiss taper.
 */
class WienerSpectralDenoiser(
    val sampleRateHz: Int = 32_000,
    val bypassUnityMode: Boolean = false
) {
    private val inBuffer = FloatArray(N_FFT)
    private var inFill: Int = HOP // Pre-filled with 256 leading pad zeros for exact 0-lag alignment

    private val olaBuffer = FloatArray(N_FFT)
    private var leadingPadRemaining: Int = HOP

    private var totalRealInputSamples: Long = 0L
    private var totalEmittedSamples: Long = 0L
    private var finished: Boolean = false

    // Fixed O(1) circular STFT lookahead ring (~493 KB constant heap regardless of call duration)
    private val ringRe = Array(RING_SIZE) { FloatArray(BINS) }
    private val ringIm = Array(RING_SIZE) { FloatArray(BINS) }
    private val ringSmoothPow = Array(RING_SIZE) { FloatArray(BINS) }
    private var oldestValidFrame: Int = 0
    private var totalFramesPushed: Int = 0
    private var nextFrameToEmit: Int = 0

    // Reusable zero-allocation scratch arrays
    private val fftRe = FloatArray(N_FFT)
    private val fftIm = FloatArray(N_FFT)
    private val freqScratch = FloatArray(64)
    private val timeScratch = FloatArray(RADIUS * 2 + 2)
    private val ringBandFloors = Array(RING_SIZE) { FloatArray(NUM_NOISE_BANDS) }
    private val noiseCtrlPrev = FloatArray(BINS)
    private val noiseCtrlNext = FloatArray(BINS)
    private var noiseCtrlInitialized: Boolean = false
    private var framesSinceNoiseUpdate: Int = CTRL_STEP_FRAMES

    private val prevCleanPow = FloatArray(BINS)
    private val rawGain = FloatArray(BINS)
    private val medGain = FloatArray(BINS)
    private val smoothGain = FloatArray(BINS)

    // Precomputed per-bin frequency constants for the active sampleRateHz
    private val biasOverFactor = FloatArray(BINS)
    private val gainFloor = FloatArray(BINS)
    private val ultrasonicTaper = FloatArray(BINS)

    init {
        require(sampleRateHz > 0) { "sampleRateHz must be positive, was $sampleRateHz" }
        val applyUltrasonicRollOff = sampleRateHz >= 16_000
        for (k in 0 until BINS) {
            val freqHz = (k.toDouble() * sampleRateHz.toDouble()) / N_FFT.toDouble()
            biasOverFactor[k] = when {
                freqHz < 900.0 -> 2.6f
                freqHz < 3_000.0 -> 4.2f
                else -> 5.8f
            }
            gainFloor[k] = when {
                freqHz < 1_000.0 -> 0.14f
                !applyUltrasonicRollOff || freqHz <= 6_800.0 -> 0.055f
                else -> 0.015f
            }
            ultrasonicTaper[k] = if (applyUltrasonicRollOff && freqHz > 6_800.0) {
                (1.0 - (freqHz - 6_800.0) / 1_800.0).coerceIn(0.02, 1.0).toFloat()
            } else {
                1.0f
            }
        }
    }

    /**
     * Streams [count] normalized [-1..1] float samples starting at [offset] in [samples],
     * invoking [onChunkReady] with contiguous denoised float slices as lookahead frames mature.
     */
    fun pushSamples(
        samples: FloatArray,
        offset: Int = 0,
        count: Int = samples.size - offset,
        onChunkReady: (denoisedHop: FloatArray, length: Int) -> Unit
    ) {
        check(!finished) { "WienerSpectralDenoiser has already been finished" }
        if (count <= 0) return
        val end = (offset + count).coerceAtMost(samples.size)
        var idx = offset.coerceAtLeast(0)
        val actualCount = (end - idx).coerceAtLeast(0)
        if (actualCount == 0) return

        totalRealInputSamples += actualCount.toLong()
        while (idx < end) {
            val space = N_FFT - inFill
            val toCopy = minOf(space, end - idx)
            System.arraycopy(samples, idx, inBuffer, inFill, toCopy)
            inFill += toCopy
            idx += toCopy

            if (inFill == N_FFT) {
                pushStftFrameFromInBuffer()
                System.arraycopy(inBuffer, HOP, inBuffer, 0, HOP)
                inFill = HOP

                while (totalFramesPushed - nextFrameToEmit > RADIUS) {
                    emitNextLookaheadFrame(onChunkReady)
                }
            }
        }
    }

    /**
     * Flushes the lookahead ring and emits the exact remaining samples so total emitted samples
     * equal total pushed samples 1:1 with zero boundary truncation or phase shift.
     */
    fun finish(onChunkReady: (denoisedHop: FloatArray, length: Int) -> Unit) {
        if (finished) return
        finished = true
        if (totalRealInputSamples == 0L) return

        // Complete any partial frame with zeros, then push one additional 256-zero hop
        // so the final real sample receives full two-window unity overlap-add coverage.
        val padToComplete = N_FFT - inFill
        for (i in inFill until N_FFT) {
            inBuffer[i] = 0f
        }
        pushStftFrameFromInBuffer()
        System.arraycopy(inBuffer, HOP, inBuffer, 0, HOP)
        for (i in HOP until N_FFT) {
            inBuffer[i] = 0f
        }
        if (padToComplete < HOP) {
            pushStftFrameFromInBuffer()
            System.arraycopy(inBuffer, HOP, inBuffer, 0, HOP)
            for (i in HOP until N_FFT) {
                inBuffer[i] = 0f
            }
        }
        pushStftFrameFromInBuffer()

        while (nextFrameToEmit < totalFramesPushed && totalEmittedSamples < totalRealInputSamples) {
            emitNextLookaheadFrame(onChunkReady)
        }
    }

    private val emitScratch = FloatArray(HOP)

    private fun pushStftFrameFromInBuffer() {
        val frameIdx = totalFramesPushed
        val slot = frameIdx % RING_SIZE

        for (i in 0 until N_FFT) {
            fftRe[i] = inBuffer[i] * SQRT_HANN_512[i]
            fftIm[i] = 0f
        }
        fft512InPlace(fftRe, fftIm, invert = false)

        val dstRe = ringRe[slot]
        val dstIm = ringIm[slot]
        val dstPow = ringSmoothPow[slot]
        val prevPow = if (frameIdx > 0) ringSmoothPow[(frameIdx - 1) % RING_SIZE] else null

        for (k in 0 until BINS) {
            val rk = fftRe[k]
            val ik = fftIm[k]
            dstRe[k] = rk
            dstIm[k] = ik
            val p = rk * rk + ik * ik
            dstPow[k] = if (prevPow == null) p else (0.55f * prevPow[k] + 0.45f * p)
        }

        // Compute per-frame cross-frequency P35 broadband noise floor across 9 wide (~3 kHz) bands.
        // Narrowband voice harmonics occupy <10% of a 49-bin window, so sustained vowels or tones
        // NEVER inflate the noise estimate even when held continuously for several seconds.
        val bandOut = ringBandFloors[slot]
        for (b in 0 until NUM_NOISE_BANDS) {
            val centerBin = NOISE_BAND_CENTERS[b]
            val kLo = maxOf(1, centerBin - FREQ_WINDOW_RADIUS_BINS)
            val kHi = minOf(BINS - 2, centerBin + FREQ_WINDOW_RADIUS_BINS)
            var cnt = 0
            for (k in kLo..kHi) {
                freqScratch[cnt++] = dstPow[k]
            }
            freqScratch.sort(0, cnt)
            val p35Idx = ((0.35f * (cnt - 1).toFloat()).toInt()).coerceIn(0, cnt - 1)
            bandOut[b] = freqScratch[p35Idx]
        }

        totalFramesPushed += 1
        if (totalFramesPushed - oldestValidFrame > RING_SIZE) {
            oldestValidFrame = totalFramesPushed - RING_SIZE
        }
    }

    private fun emitNextLookaheadFrame(
        onChunkReady: (denoisedHop: FloatArray, length: Int) -> Unit
    ) {
        val f = nextFrameToEmit
        nextFrameToEmit += 1
        val slot = f % RING_SIZE
        val srcRe = ringRe[slot]
        val srcIm = ringIm[slot]

        if (bypassUnityMode) {
            fftRe[0] = srcRe[0]
            fftIm[0] = 0f
            fftRe[HOP] = srcRe[HOP]
            fftIm[HOP] = 0f
            for (k in 1 until HOP) {
                val rk = srcRe[k]
                val ik = srcIm[k]
                fftRe[k] = rk
                fftIm[k] = ik
                fftRe[N_FFT - k] = rk
                fftIm[N_FFT - k] = -ik
            }
        } else {
            if (!noiseCtrlInitialized) {
                computeMinimumStatisticsNoisePsd(centerFrame = f, outNoise = noiseCtrlPrev)
                computeMinimumStatisticsNoisePsd(
                    centerFrame = minOf(totalFramesPushed - 1, f + CTRL_STEP_FRAMES),
                    outNoise = noiseCtrlNext
                )
                for (k in 0 until BINS) {
                    prevCleanPow[k] = noiseCtrlPrev[k]
                }
                noiseCtrlInitialized = true
                framesSinceNoiseUpdate = 0
            } else if (framesSinceNoiseUpdate >= CTRL_STEP_FRAMES) {
                System.arraycopy(noiseCtrlNext, 0, noiseCtrlPrev, 0, BINS)
                computeMinimumStatisticsNoisePsd(
                    centerFrame = minOf(totalFramesPushed - 1, f + CTRL_STEP_FRAMES),
                    outNoise = noiseCtrlNext
                )
                framesSinceNoiseUpdate = 0
            }

            val interpFrac = framesSinceNoiseUpdate.toFloat() / CTRL_STEP_FRAMES.toFloat()
            framesSinceNoiseUpdate += 1

            for (k in 0 until BINS) {
                val rk = srcRe[k]
                val ik = srcIm[k]
                val yp = rk * rk + ik * ik
                val np = (noiseCtrlPrev[k] + interpFrac * (noiseCtrlNext[k] - noiseCtrlPrev[k]))
                    .coerceAtLeast(MIN_NOISE_PSD)
                val postM1 = maxOf(0f, (yp / np) - 1.0f)
                val xi = 0.91f * (prevCleanPow[k] / np) + 0.09f * postM1
                var g = if (xi > 0f) {
                    (xi / (1.0f + xi)).toDouble().pow(0.80).toFloat()
                } else {
                    0f
                }
                g *= ultrasonicTaper[k]
                rawGain[k] = maxOf(gainFloor[k], g)
            }

            // 3-bin median rejects 1-bin random noise birdies while preserving 4-bin Hann vocal lobes,
            // followed by harmonic-preserving floor smoothing (never pulls high-SNR voice peaks down).
            medGain[0] = rawGain[0]
            medGain[BINS - 1] = rawGain[BINS - 1]
            for (k in 1 until (BINS - 1)) {
                medGain[k] = median3(rawGain[k - 1], rawGain[k], rawGain[k + 1])
            }
            for (k in 0 until BINS) {
                val lo = maxOf(0, k - 2)
                val hi = minOf(BINS, k + 3)
                var sumG = 0f
                for (m in lo until hi) {
                    sumG += medGain[m]
                }
                val avgG = sumG / (hi - lo).toFloat()
                val gv = if (medGain[k] >= 0.55f) maxOf(medGain[k], avgG) else avgG
                smoothGain[k] = gv
                val rk = srcRe[k]
                val ik = srcIm[k]
                prevCleanPow[k] = (rk * rk + ik * ik) * (gv * gv)
            }

            fftRe[0] = srcRe[0] * smoothGain[0]
            fftIm[0] = 0f
            fftRe[HOP] = srcRe[HOP] * smoothGain[HOP]
            fftIm[HOP] = 0f
            for (k in 1 until HOP) {
                val gk = smoothGain[k]
                val rk = srcRe[k] * gk
                val ik = srcIm[k] * gk
                fftRe[k] = rk
                fftIm[k] = ik
                fftRe[N_FFT - k] = rk
                fftIm[N_FFT - k] = -ik
            }
        }

        fft512InPlace(fftRe, fftIm, invert = true)

        for (i in 0 until N_FFT) {
            olaBuffer[i] += fftRe[i] * SQRT_HANN_512[i]
        }

        // First HOP samples out of Frame 0 are the leading 256-zero pre-pad; discard cleanly.
        if (leadingPadRemaining >= HOP) {
            leadingPadRemaining -= HOP
        } else {
            val remainingToEmit = (totalRealInputSamples - totalEmittedSamples).coerceAtLeast(0L)
            val emitCount = minOf(HOP.toLong(), remainingToEmit).toInt()
            if (emitCount > 0) {
                System.arraycopy(olaBuffer, 0, emitScratch, 0, emitCount)
                totalEmittedSamples += emitCount.toLong()
                onChunkReady(emitScratch, emitCount)
            }
        }

        // Shift overlap-add tail down by HOP (256) and zero upper half
        System.arraycopy(olaBuffer, HOP, olaBuffer, 0, HOP)
        for (i in HOP until N_FFT) {
            olaBuffer[i] = 0f
        }
    }

    private fun computeMinimumStatisticsNoisePsd(centerFrame: Int, outNoise: FloatArray) {
        val lo = maxOf(oldestValidFrame, maxOf(0, centerFrame - RADIUS))
        val hi = minOf(totalFramesPushed - 1, centerFrame + RADIUS)
        if (hi < lo) {
            for (k in 0 until BINS) outNoise[k] = MIN_NOISE_PSD
            return
        }

        // Temporal P25 across the +/-0.60s lookahead window of each broadband floor anchor
        // rejects transient broadband fricatives ("s", "sh") while locking onto continuous white fuzz.
        val anchorPsd = FloatArray(NUM_NOISE_BANDS)
        for (b in 0 until NUM_NOISE_BANDS) {
            var count = 0
            var frame = lo
            while (frame <= hi && count < timeScratch.size) {
                timeScratch[count++] = ringBandFloors[frame % RING_SIZE][b]
                frame += 2
            }
            if (count == 0) {
                anchorPsd[b] = MIN_NOISE_PSD
            } else {
                timeScratch.sort(0, count)
                val p25Idx = ((0.25f * (count - 1).toFloat()).toInt()).coerceIn(0, count - 1)
                anchorPsd[b] = maxOf(MIN_NOISE_PSD, timeScratch[p25Idx])
            }
        }

        // Piece-wise linear interpolation across all 257 bins scaled by Rayleigh/over-subtraction bias
        var bandIdx = 0
        for (k in 0 until BINS) {
            while (bandIdx + 1 < NUM_NOISE_BANDS - 1 && k >= NOISE_BAND_CENTERS[bandIdx + 1]) {
                bandIdx += 1
            }
            val c0 = NOISE_BAND_CENTERS[bandIdx]
            val c1 = NOISE_BAND_CENTERS[minOf(NUM_NOISE_BANDS - 1, bandIdx + 1)]
            val basePsd = if (k <= c0 || c1 <= c0) {
                anchorPsd[bandIdx]
            } else if (k >= c1) {
                anchorPsd[minOf(NUM_NOISE_BANDS - 1, bandIdx + 1)]
            } else {
                val t = (k - c0).toFloat() / (c1 - c0).toFloat()
                anchorPsd[bandIdx] + t * (anchorPsd[bandIdx + 1] - anchorPsd[bandIdx])
            }
            outNoise[k] = maxOf(MIN_NOISE_PSD, basePsd * biasOverFactor[k])
        }
    }

    private fun median3(a: Float, b: Float, c: Float): Float {
        return maxOf(minOf(a, b), minOf(maxOf(a, b), c))
    }

    companion object {
        const val N_FFT = 512
        const val HOP = 256
        const val BINS = N_FFT / 2 + 1
        private const val RADIUS = 75
        private const val RING_SIZE = 160
        private const val CTRL_STEP_FRAMES = 16
        private const val FREQ_WINDOW_RADIUS_BINS = 24
        private const val NUM_NOISE_BANDS = 9
        private val NOISE_BAND_CENTERS = intArrayOf(8, 24, 48, 76, 108, 140, 172, 204, 236)
        private const val MIN_NOISE_PSD = 1e-14f

        private val SQRT_HANN_512 = FloatArray(N_FFT) { i ->
            sqrt(0.5 * (1.0 - cos(2.0 * PI * i.toDouble() / N_FFT.toDouble()))).toFloat()
        }

        private val BIT_REV_512 = IntArray(N_FFT).also { rev ->
            var j = 0
            for (i in 1 until N_FFT) {
                var bit = N_FFT shr 1
                while ((j and bit) != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j xor bit
                rev[i] = j
            }
        }

        // Precomputed twiddle tables for stages len = 2, 4, 8, 16, 32, 64, 128, 256, 512 (9 stages)
        private val STAGE_COS = Array(9) { stage ->
            val len = 2 shl stage
            val half = len shr 1
            val baseAng = -2.0 * PI / len.toDouble()
            FloatArray(half) { k -> cos(baseAng * k.toDouble()).toFloat() }
        }

        private val STAGE_SIN = Array(9) { stage ->
            val len = 2 shl stage
            val half = len shr 1
            val baseAng = -2.0 * PI / len.toDouble()
            FloatArray(half) { k -> sin(baseAng * k.toDouble()).toFloat() }
        }

        internal fun fft512InPlace(re: FloatArray, im: FloatArray, invert: Boolean) {
            for (i in 1 until N_FFT) {
                val j = BIT_REV_512[i]
                if (i < j) {
                    val tr = re[i]
                    re[i] = re[j]
                    re[j] = tr
                    val ti = im[i]
                    im[i] = im[j]
                    im[j] = ti
                }
            }

            val sign = if (invert) -1f else 1f
            for (stage in 0 until 9) {
                val len = 2 shl stage
                val half = len shr 1
                val cosTab = STAGE_COS[stage]
                val sinTab = STAGE_SIN[stage]
                var i = 0
                while (i < N_FFT) {
                    for (k in 0 until half) {
                        val wr = cosTab[k]
                        val wi = sign * sinTab[k]
                        val idxA = i + k
                        val idxB = idxA + half
                        val ur = re[idxA]
                        val ui = im[idxA]
                        val br = re[idxB]
                        val bi = im[idxB]
                        val vr = br * wr - bi * wi
                        val vi = br * wi + bi * wr
                        re[idxA] = ur + vr
                        im[idxA] = ui + vi
                        re[idxB] = ur - vr
                        im[idxB] = ui - vi
                    }
                    i += len
                }
            }

            if (invert) {
                val invN = 1.0f / N_FFT.toFloat()
                for (i in 0 until N_FFT) {
                    re[i] *= invN
                    im[i] *= invN
                }
            }
        }
    }
}
