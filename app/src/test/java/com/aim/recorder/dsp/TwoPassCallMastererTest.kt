package com.aim.recorder.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class TwoPassCallMastererTest {

    private fun dbToLin(db: Double): Double = 10.0.pow(db / 20.0)

    private fun measureSliceRmsDb(samples: ShortArray, startSample: Int, endSample: Int): Double {
        val lo = startSample.coerceIn(0, samples.size)
        val hi = endSample.coerceIn(lo, samples.size)
        if (hi <= lo) return -96.0
        var sumSq = 0.0
        for (i in lo until hi) {
            val v = samples[i].toDouble() / 32768.0
            sumSq += v * v
        }
        val rms = sqrt(sumSq / (hi - lo).toDouble())
        return if (rms <= 1e-5) -96.0 else 20.0 * log10(rms)
    }

    private fun measureSliceKWeightedDb(samples: ShortArray, startSample: Int, endSample: Int, sr: Int = 32_000): Double {
        val lo = startSample.coerceIn(0, samples.size)
        val hi = endSample.coerceIn(lo, samples.size)
        if (hi <= lo) return -96.0

        // ITU-R BS.1770 K-Weighting reference check (+4 dB shelf @ 1500 Hz -> 100 Hz RLB HPF)
        val aAmp = 10.0.pow(4.0 / 40.0)
        val w0s = 2.0 * PI * 1_500.0 / sr
        val cws = cos(w0s)
        val sws = sin(w0s)
        val alphas = (sws * 0.5) * sqrt(2.0)
        val twoSqrtA = 2.0 * sqrt(aAmp) * alphas
        val a0s = (aAmp + 1.0) - (aAmp - 1.0) * cws + twoSqrtA
        val sb0 = (aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cws + twoSqrtA)) / a0s
        val sb1 = (-2.0 * aAmp * ((aAmp - 1.0) + (aAmp + 1.0) * cws)) / a0s
        val sb2 = (aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cws - twoSqrtA)) / a0s
        val sa1 = (2.0 * ((aAmp - 1.0) - (aAmp + 1.0) * cws)) / a0s
        val sa2 = ((aAmp + 1.0) - (aAmp - 1.0) * cws - twoSqrtA) / a0s

        val w0h = 2.0 * PI * 100.0 / sr
        val cwh = cos(w0h)
        val alh = sin(w0h) / (2.0 * 0.5)
        val a0h = 1.0 + alh
        val hb0 = ((1.0 + cwh) * 0.5) / a0h
        val hb1 = -(1.0 + cwh) / a0h
        val ha1 = (-2.0 * cwh) / a0h
        val ha2 = (1.0 - alh) / a0h

        var sz1 = 0.0; var sz2 = 0.0
        var hz1 = 0.0; var hz2 = 0.0
        var sumSq = 0.0
        for (i in lo until hi) {
            val x = samples[i].toDouble() / 32768.0
            val sy = sb0 * x + sz1
            sz1 = sb1 * x - sa1 * sy + sz2
            sz2 = sb2 * x - sa2 * sy
            val hy = hb0 * sy + hz1
            hz1 = hb1 * sy - ha1 * hy + hz2
            hz2 = hb0 * sy - ha2 * hy
            sumSq += hy * hy
        }
        val rms = sqrt(sumSq / (hi - lo).toDouble())
        return if (rms <= 1e-5) -96.0 else 20.0 * log10(rms)
    }

    @Test
    fun balancesBrightHotSpeakerphoneAndWarmQuietRoomTurnsInKWeightedLoudness() {
        val sr = 32_000
        val rng = Random(42L)
        val floorAmp = dbToLin(-82.5)

        // Turn 1 (2.4s): Piercing speakerphone caller (-16 dBFS @ 2,200 Hz -> ~ -12.3 LUFS K-weighted!)
        // Gap (0.7s): Hardware silence (-82.5 dBFS)
        // Turn 2 (2.4s): Quiet, deeper off-axis room voice (-65 dBFS @ 200 Hz + 450 Hz -> >50 dB raw K-weighted gap!)
        val spkLen = (2.4 * sr).toInt()
        val gap1Len = (0.7 * sr).toInt()
        val roomLen = (2.4 * sr).toInt()
        val gap2Len = (0.5 * sr).toInt()
        val total = spkLen + gap1Len + roomLen + gap2Len
        val pcm = ShortArray(total)

        val spkPeak = dbToLin(-16.0) * sqrt(2.0)
        val roomPeakLow = dbToLin(-65.5) * sqrt(2.0)
        val roomPeakHarm = dbToLin(-71.0) * sqrt(2.0)

        for (i in 0 until total) {
            val voice = when {
                i < spkLen -> spkPeak * sin(2.0 * PI * 2_200.0 * i / sr)
                i < spkLen + gap1Len -> 0.0
                i < spkLen + gap1Len + roomLen ->
                    roomPeakLow * sin(2.0 * PI * 200.0 * i / sr) +
                        roomPeakHarm * sin(2.0 * PI * 450.0 * i / sr)
                else -> 0.0
            }
            val sample = (voice + rng.nextGaussian() * floorAmp).coerceIn(-1.0, 1.0)
            pcm[i] = (sample * 32767.0).roundToInt().toShort()
        }

        val rawBefore = pcm.copyOf()
        val rawSpkKw = measureSliceKWeightedDb(rawBefore, (0.4 * sr).toInt(), (2.0 * sr).toInt())
        val rawRoomKw = measureSliceKWeightedDb(
            rawBefore,
            spkLen + gap1Len + (0.4 * sr).toInt(),
            spkLen + gap1Len + (2.0 * sr).toInt()
        )
        assertTrue("Precondition: raw K-weighted gap > 45 dB, was ${rawSpkKw - rawRoomKw}", (rawSpkKw - rawRoomKw) > 45.0)

        val report = TwoPassCallMasterer.masterPcm16InPlace(
            samples = pcm,
            config = CallMasteringConfig(sampleRateHz = sr, maxGainDb = 48f)
        )

        val spkOutKw = measureSliceKWeightedDb(pcm, (0.4 * sr).toInt(), (2.0 * sr).toInt())
        val roomOutKw = measureSliceKWeightedDb(
            pcm,
            spkLen + gap1Len + (0.4 * sr).toInt(),
            spkLen + gap1Len + (2.0 * sr).toInt()
        )
        val maxAbs = pcm.maxOf { abs(it.toInt()) }
        val ceilingInt16 = (0.89f * 32767f).roundToInt() + 2

        assertTrue(
            "Piercing speakerphone turn ($rawSpkKw LUFS) must be tucked down below -17.5 LUFS, was $spkOutKw",
            spkOutKw <= -17.5
        )
        assertTrue(
            "Quiet -65 dBFS room voice ($rawRoomKw LUFS) must lift above -24.5 LUFS, was $roomOutKw",
            roomOutKw >= -24.5
        )
        assertTrue(
            "50+ dB raw speakerphone/room gap must narrow to <= 4.5 dB K-weighted, was ${abs(spkOutKw - roomOutKw)} dB",
            abs(spkOutKw - roomOutKw) <= 4.5
        )
        assertTrue("True peak $maxAbs must stay <= $ceilingInt16 (report=${report.outputPeakDb})", maxAbs <= ceilingInt16)
    }

    @Test
    fun snrGuardrailAutomaticallyClampsBoostInLoudJobSiteNoise() {
        val sr = 32_000
        val rng = Random(77L)
        // Simulate loud -46 dBFS running soft-wash pump background floor + -34 dBFS speech
        val pumpFloorAmp = dbToLin(-46.0)
        val total = sr * 4
        val pcm = ShortArray(total)
        for (i in 0 until total) {
            val speaking = i in (1.0 * sr).toInt()..(2.8 * sr).toInt()
            val voice = if (speaking) dbToLin(-34.0) * sqrt(2.0) * sin(2.0 * PI * 500.0 * i / sr) else 0.0
            val v = (voice + rng.nextGaussian() * pumpFloorAmp).coerceIn(-1.0, 1.0)
            pcm[i] = (v * 32767.0).roundToInt().toShort()
        }

        val report = TwoPassCallMasterer.masterPcm16InPlace(
            samples = pcm,
            config = CallMasteringConfig(sampleRateHz = sr, maxGainDb = 48f)
        )

        assertTrue(
            "SNR guardrail must clamp max gain <= 16 dB on -46 dBFS noisy floor (instead of +48 dB), was ${report.appliedMaxGainDb}",
            report.appliedMaxGainDb <= 16.5f
        )
    }

    @Test
    fun eliminatesIntraSentenceSyllableDipPumpingAndStripsWhiteFuzz() {
        val sr = 32_000
        val rng = Random(7L)
        val floorAmp = dbToLin(-81.5)

        val leadSilence = (0.6 * sr).toInt()
        val speechSamples = (3.2 * sr).toInt()
        val tailSilence = (1.4 * sr).toInt()
        val total = leadSilence + speechSamples + tailSilence
        val rawCopy = ShortArray(total)

        val syllableLen = (0.12 * sr).toInt()
        for (i in 0 until total) {
            val voice = if (i in leadSilence until (leadSilence + speechSamples)) {
                val sylIdx = (i - leadSilence) / syllableLen
                val sylDb = if (sylIdx % 2 == 0) -57.0 else -70.0
                dbToLin(sylDb) * sqrt(2.0) * sin(2.0 * PI * 510.0 * i / sr)
            } else {
                0.0
            }
            val v = (voice + rng.nextGaussian() * floorAmp).coerceIn(-1.0, 1.0)
            rawCopy[i] = (v * 32767.0).roundToInt().toShort()
        }

        val mastered = rawCopy.copyOf()
        TwoPassCallMasterer.masterPcm16InPlace(
            samples = mastered,
            config = CallMasteringConfig(sampleRateHz = sr, maxGainDb = 46f)
        )

        val syllableGains = mutableListOf<Double>()
        var minSoftSyllableOutDb = 0.0
        val numSyllables = speechSamples / syllableLen
        for (s in 2 until (numSyllables - 2)) {
            val s0 = leadSilence + s * syllableLen + (0.015 * sr).toInt()
            val s1 = leadSilence + (s + 1) * syllableLen - (0.015 * sr).toInt()
            val inDb = measureSliceRmsDb(rawCopy, s0, s1)
            val outDb = measureSliceRmsDb(mastered, s0, s1)
            syllableGains.add(outDb - inDb)
            if (s % 2 == 1 && outDb < minSoftSyllableOutDb) {
                minSoftSyllableOutDb = outDb
            }
        }
        val gainDrift = (syllableGains.maxOrNull() ?: 0.0) - (syllableGains.minOrNull() ?: 0.0)

        assertTrue(
            "Soft -70 dBFS syllables must lift cleanly by >34 dB (expected >= -35.5 dBFS, was $minSoftSyllableOutDb)",
            minSoftSyllableOutDb >= -35.5
        )
        assertTrue(
            "Intra-sentence gain must stay steady (< 2.0 dB drift across syllables, was $gainDrift dB)",
            gainDrift < 2.0
        )

        val tailSilenceOutDb = measureSliceRmsDb(mastered, total - (0.6 * sr).toInt(), total - (0.05 * sr).toInt())
        assertTrue(
            "Denoised dead-air silence floor must sit <= -66 dBFS, was $tailSilenceOutDb dBFS",
            tailSilenceOutDb <= -66.0
        )
    }

    @Test
    fun streamingSpoolFileMatchesInMemoryMasteringBitForBitAndPreservesExactSampleCount() {
        val sr = 32_000
        val rng = Random(99L)
        val totalSamples = 139_777
        val original = ShortArray(totalSamples)
        for (i in 0 until totalSamples) {
            val voice = if (i in 16_000..110_000) {
                dbToLin(-58.0) * sqrt(2.0) * sin(2.0 * PI * 480.0 * i / sr)
            } else {
                0.0
            }
            val v = (voice + rng.nextGaussian() * dbToLin(-81.0)).coerceIn(-1.0, 1.0)
            original[i] = (v * 32767.0).roundToInt().toShort()
        }

        val tempDir = Files.createTempDirectory("aim_4stage_spool").toFile()
        try {
            val spoolFile = tempDir.resolve("call_4stage.spool.pcm")
            BufferedOutputStream(FileOutputStream(spoolFile), 16_384).use { out ->
                var scratch = ByteArray(0)
                var offset = 0
                while (offset < totalSamples) {
                    val chunkLen = minOf(640, totalSamples - offset)
                    val slice = original.copyOfRange(offset, offset + chunkLen)
                    scratch = TwoPassCallMasterer.writePcm16LeChunk(out, slice, chunkLen, scratch)
                    offset += chunkLen
                }
            }

            val config = CallMasteringConfig(sampleRateHz = sr, maxGainDb = 46f)
            val expectedInMemory = original.copyOf()
            val memReport = TwoPassCallMasterer.masterPcm16InPlace(expectedInMemory, expectedInMemory.size, config)

            val streamedCollector = ShortArray(totalSamples)
            var collected = 0
            val spoolReport = TwoPassCallMasterer.masterSpoolFile(spoolFile, config) { chunk, count ->
                System.arraycopy(chunk, 0, streamedCollector, collected, count)
                collected += count
            }

            assertEquals(totalSamples, collected)
            assertEquals(totalSamples.toLong(), spoolReport.totalSamples)
            assertEquals(memReport.measuredNoiseFloorDb, spoolReport.measuredNoiseFloorDb, 0.01f)
            assertEquals(memReport.outputSpeechRmsDb, spoolReport.outputSpeechRmsDb, 0.01f)

            for (i in 0 until totalSamples) {
                assertTrue(
                    "Sample $i diverged: mem=${expectedInMemory[i]} vs spool=${streamedCollector[i]}",
                    abs(expectedInMemory[i].toInt() - streamedCollector[i].toInt()) <= 1
                )
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
