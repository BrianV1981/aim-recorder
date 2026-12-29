package com.aim.recorder.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class AdaptiveAgcProcessorTest {

    private fun generateSine(
        rmsDb: Double,
        freqHz: Double = 600.0,
        sampleRateHz: Int = 32_000,
        durationMs: Int = 1000
    ): FloatArray {
        val count = (sampleRateHz * durationMs) / 1000
        val rmsLinear = 10.0.pow(rmsDb / 20.0)
        val peakAmplitude = rmsLinear * sqrt(2.0)
        return FloatArray(count) { n ->
            (peakAmplitude * sin(2.0 * PI * freqHz * n / sampleRateHz)).toFloat()
        }
    }

    private fun measureTailRmsDb(samples: FloatArray, tailFraction: Double = 0.25): Double {
        val start = (samples.size * (1.0 - tailFraction)).toInt().coerceIn(0, samples.lastIndex)
        var sumSq = 0.0
        var n = 0
        for (i in start until samples.size) {
            sumSq += samples[i].toDouble() * samples[i].toDouble()
            n++
        }
        return 20.0 * log10(sqrt(sumSq / n).coerceAtLeast(1e-9))
    }

    @Test
    fun liftsQuietFarEndVoiceTowardTargetWithinConfiguredMaxGain() {
        val agc = AdaptiveAgcProcessor(
            sampleRateHz = 32_000,
            targetRmsDb = -16f,
            minGainDb = 0f,
            maxGainDb = 18f,
            noiseGateThresholdDb = -48f,
            attackMs = 5f,
            releaseMs = 250f
        )

        // Quiet far-end earpiece audio at -34 dBFS should be boosted ~+18 dB to reach -16 dBFS.
        val quietFarEnd = generateSine(rmsDb = -34.0, durationMs = 1500)
        agc.processBlock(quietFarEnd)

        val outputRmsDb = measureTailRmsDb(quietFarEnd)
        assertTrue("Expected boosted gain >= 14 dB, was ${agc.currentGainDb}", agc.currentGainDb >= 14f)
        assertEquals(-16.0, outputRmsDb, 2.0)
    }

    @Test
    fun noiseGatePreventsPumpingSilenceOrAmbientFloorNoise() {
        val agc = AdaptiveAgcProcessor(
            sampleRateHz = 32_000,
            targetRmsDb = -16f,
            maxGainDb = 20f,
            noiseGateThresholdDb = -48f
        )

        // Ambient room noise at -60 dBFS (well below -48 dBFS noise gate).
        val floorNoise = generateSine(rmsDb = -60.0, durationMs = 1000)
        agc.processBlock(floorNoise)

        assertEquals(0f, agc.currentGainDb, 0.2f)
    }

    @Test
    fun fastAttackRapidlyReducesGainWhenLoudNearEndInterrupts() {
        val agc = AdaptiveAgcProcessor(
            sampleRateHz = 32_000,
            targetRmsDb = -16f,
            minGainDb = 0f,
            maxGainDb = 18f,
            attackMs = 5f,
            releaseMs = 250f
        )

        // Ramp gain up on quiet far-end audio first.
        val quietFarEnd = generateSine(rmsDb = -34.0, durationMs = 1200)
        agc.processBlock(quietFarEnd)
        val liftedGainDb = agc.currentGainDb
        assertTrue("Expected AGC to lift quiet speech > 12 dB, was $liftedGainDb", liftedGainDb > 12f)

        // Sudden loud near-end voice at -6 dBFS for just 30 ms should pull gain way down quickly.
        val loudNearEnd = generateSine(rmsDb = -6.0, durationMs = 30)
        agc.processBlock(loudNearEnd)

        assertTrue(
            "Expected fast attack to pull gain below 3 dB within 30 ms, was ${agc.currentGainDb} dB",
            agc.currentGainDb < 3f
        )
    }

    @Test
    fun resetRestoresInitialUnityGainAndDeterminism() {
        val agc = AdaptiveAgcProcessor(sampleRateHz = 32_000, maxGainDb = 16f)
        val quiet = generateSine(rmsDb = -32.0, durationMs = 500)
        val first = quiet.copyOf()
        val second = quiet.copyOf()

        agc.processBlock(first)
        assertTrue(agc.currentGainDb > 5f)

        agc.reset()
        assertEquals(0f, agc.currentGainDb, 1e-4f)

        agc.processBlock(second)
        for (i in first.indices) {
            assertEquals(first[i], second[i], 1e-6f)
        }
    }

    @Test
    fun speechHangoverAndSoftKneeEliminateMidSentenceGateChatterPumping() {
        val agc = AdaptiveAgcProcessor(
            sampleRateHz = 32_000,
            targetRmsDb = -18f,
            minGainDb = 0f,
            maxGainDb = 34f,
            noiseGateThresholdDb = -68f,
            noiseGateCloseDb = -75f,
            gateFloorGainDb = 12f,
            gateHoldMs = 350f,
            gateReleaseMs = 260f,
            attackMs = 12f,
            releaseMs = 280f,
            rmsWindowMs = 45f
        )

        // Ramp up on normal stationary Galaxy S23 cellular speech (-58 dBFS raw).
        val activeVowel = generateSine(rmsDb = -58.0, durationMs = 1200)
        agc.processBlock(activeVowel)
        val speechGainDb = agc.currentGainDb
        assertTrue("Expected speech gain >= 32 dB, was $speechGainDb", speechGainDb >= 32f)

        // Brief 200 ms soft syllable / consonant dip to -71 dBFS (below -68 dBFS open threshold)
        // MUST NOT slam gain down via 12 ms attack; 350 ms speech hangover keeps gain steady.
        val softSyllableDip = generateSine(rmsDb = -71.0, durationMs = 200)
        agc.processBlock(softSyllableDip)
        assertTrue(
            "Expected hangover to preserve gain within 1 dB during 200 ms syllable dip, was ${agc.currentGainDb} vs $speechGainDb",
            (speechGainDb - agc.currentGainDb) <= 1.0f
        )

        // Even a 150 ms inter-word pause at -80 dBFS must hold gain without dropping off a cliff.
        val briefPause = generateSine(rmsDb = -80.0, durationMs = 150)
        agc.processBlock(briefPause)
        assertTrue(
            "Expected inter-word pause within hangover budget to retain >= 30 dB gain, was ${agc.currentGainDb}",
            agc.currentGainDb >= 30f
        )

        // Extended 1.8s silence (-82 dBFS) smoothly decays to +12 dB resting floor (never 0 dB slam).
        val sustainedSilence = generateSine(rmsDb = -82.0, durationMs = 1800)
        agc.processBlock(sustainedSilence)
        assertEquals(12.0f, agc.currentGainDb, 1.5f)
    }
}
