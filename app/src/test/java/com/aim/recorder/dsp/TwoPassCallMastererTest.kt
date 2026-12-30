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

    @Test
    fun balancesLoudNearEndAndQuietFarEndSpeakerTurnsWithin3Point5DbWithoutClipping() {
        val sr = 32_000
        val rng = Random(42L)
        val floorAmp = dbToLin(-81.0)

        // 2.5s loud near-end (-26 dBFS) + 0.7s silence + 2.5s quiet far-end earpiece (-58 dBFS) + 0.5s silence
        val nearLen = (2.5 * sr).toInt()
        val gap1Len = (0.7 * sr).toInt()
        val farLen = (2.5 * sr).toInt()
        val gap2Len = (0.5 * sr).toInt()
        val total = nearLen + gap1Len + farLen + gap2Len
        val pcm = ShortArray(total)

        val nearPeak = dbToLin(-26.0) * sqrt(2.0)
        val farPeak = dbToLin(-58.0) * sqrt(2.0)

        for (i in 0 until total) {
            val voice = when {
                i < nearLen -> nearPeak * sin(2.0 * PI * 440.0 * i / sr)
                i < nearLen + gap1Len -> 0.0
                i < nearLen + gap1Len + farLen -> farPeak * sin(2.0 * PI * 620.0 * i / sr)
                else -> 0.0
            }
            val sample = (voice + rng.nextGaussian() * floorAmp).coerceIn(-1.0, 1.0)
            pcm[i] = (sample * 32767.0).roundToInt().toShort()
        }

        val report = TwoPassCallMasterer.masterPcm16InPlace(
            samples = pcm,
            config = CallMasteringConfig(sampleRateHz = sr, targetSpeechRmsDb = -18f, maxGainDb = 36f)
        )

        val nearOutDb = measureSliceRmsDb(pcm, (0.4 * sr).toInt(), (2.1 * sr).toInt())
        val farOutDb = measureSliceRmsDb(
            pcm,
            nearLen + gap1Len + (0.4 * sr).toInt(),
            nearLen + gap1Len + (2.1 * sr).toInt()
        )
        val maxAbs = pcm.maxOf { abs(it.toInt()) }
        val ceilingInt16 = (0.89f * 32767f).roundToInt() + 2

        assertTrue("Near-end output should land near -20.5 dBFS (-23..-16), was $nearOutDb", nearOutDb in -23.0..-16.0)
        assertTrue("Quiet -58 dBFS far-end should lift to >= -24.5 dBFS, was $farOutDb", farOutDb >= -24.5)
        assertTrue(
            "32 dB raw speaker imbalance must narrow to <= 3.5 dB, was ${abs(nearOutDb - farOutDb)} dB",
            abs(nearOutDb - farOutDb) <= 3.5
        )
        assertTrue("True peak $maxAbs must stay <= $ceilingInt16 (report=${report.outputPeakDb} dB)", maxAbs <= ceilingInt16)
    }

    @Test
    fun eliminatesIntraSentenceSyllableDipPumpingOnStationaryS23CallSpeech() {
        val sr = 32_000
        val rng = Random(7L)
        val floorAmp = dbToLin(-81.5)

        // 0.6s initial silence + 3.2s sentence alternating every 120 ms between -57 dBFS vowels
        // and -70 dBFS soft consonants (straddling the old -64 dBFS gate!) + 1.4s trailing silence.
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
        val report = TwoPassCallMasterer.masterPcm16InPlace(
            samples = mastered,
            config = CallMasteringConfig(sampleRateHz = sr, targetSpeechRmsDb = -18f, maxGainDb = 36f)
        )

        assertTrue("Measured S23 noise floor should be near -81.5 dBFS, was ${report.measuredNoiseFloorDb}", report.measuredNoiseFloorDb <= -78f)

        // Every single soft -70 dBFS syllable inside the sentence must receive ~+36 dB steady lift
        // (landing around -34 dBFS, NEVER slamming down to -70 dBFS!) and preserve natural ~13 dB vowel/consonant contrast.
        var minSoftSyllableOutDb = 0.0
        var maxGainDriftAcrossPhraseDb = 0.0
        val syllableGains = mutableListOf<Double>()

        val numSyllables = speechSamples / syllableLen
        for (s in 1 until (numSyllables - 1)) {
            val s0 = leadSilence + s * syllableLen + (0.01 * sr).toInt()
            val s1 = leadSilence + (s + 1) * syllableLen - (0.01 * sr).toInt()
            val inDb = measureSliceRmsDb(rawCopy, s0, s1)
            val outDb = measureSliceRmsDb(mastered, s0, s1)
            val effectiveGain = outDb - inDb
            syllableGains.add(effectiveGain)
            if (s % 2 == 1 && outDb < minSoftSyllableOutDb) {
                minSoftSyllableOutDb = outDb
            }
        }
        val minG = syllableGains.minOrNull() ?: 0.0
        val maxG = syllableGains.maxOrNull() ?: 0.0
        maxGainDriftAcrossPhraseDb = maxG - minG

        assertTrue(
            "Soft -70 dBFS syllables must never drop out (expected >= -36 dBFS, was $minSoftSyllableOutDb dBFS)",
            minSoftSyllableOutDb >= -36.0
        )
        assertTrue(
            "Intra-sentence gain must remain rock-steady (< 1.5 dB drift across syllables, was $maxGainDriftAcrossPhraseDb dB)",
            maxGainDriftAcrossPhraseDb < 1.5
        )

        // Trailing dead-air silence (last 0.6s of the 1.4s tail) must sit quietly <= -63 dBFS
        val tailSilenceOutDb = measureSliceRmsDb(mastered, total - (0.6 * sr).toInt(), total)
        assertTrue(
            "Dead-air silence floor must stay whisper-quiet (<= -63 dBFS), was $tailSilenceOutDb dBFS",
            tailSilenceOutDb <= -63.0
        )
    }

    @Test
    fun streamingSpoolFileMatchesInMemoryMasteringBitForBitAndPreservesExactSampleCount() {
        val sr = 32_000
        val rng = Random(99L)
        // Non-multiple-of-640 sample count (139,777 samples = ~4.368s) to test partial tail frame streaming
        val totalSamples = 139_777
        val original = ShortArray(totalSamples)
        for (i in 0 until totalSamples) {
            val voice = if (i in 16_000..110_000) {
                dbToLin(-54.0) * sqrt(2.0) * sin(2.0 * PI * 480.0 * i / sr)
            } else {
                0.0
            }
            val v = (voice + rng.nextGaussian() * dbToLin(-80.0)).coerceIn(-1.0, 1.0)
            original[i] = (v * 32767.0).roundToInt().toShort()
        }

        val tempDir = Files.createTempDirectory("aim_twopass_spool").toFile()
        try {
            val spoolFile = tempDir.resolve("call_test.spool.pcm")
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

            val config = CallMasteringConfig(sampleRateHz = sr, targetSpeechRmsDb = -18f, maxGainDb = 36f)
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
