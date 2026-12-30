package com.aim.recorder.dsp

import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.storage.RecordingSettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class AudioDspPipelineTest {

    private fun sinePcm16(
        rmsDb: Double,
        freqHz: Double,
        sampleRateHz: Int = 32_000,
        sampleCount: Int = 3_200,
        dcOffset: Double = 0.0
    ): ShortArray {
        val peak = 10.0.pow(rmsDb / 20.0) * sqrt(2.0)
        return ShortArray(sampleCount) { n ->
            val v = (dcOffset + peak * sin(2.0 * PI * freqHz * n / sampleRateHz)).coerceIn(-1.0, 1.0)
            (v * 32767.0).roundToInt().toShort()
        }
    }

    @Test
    fun fullChainRemovesDcRumbleAndBoostsQuietSpeech() {
        val pipeline = AudioDspPipeline(
            DspConfig(
                sampleRateHz = 32_000,
                enableHighPass = true,
                highPassCutoffHz = 80.0,
                enableAgc = true,
                agcTargetRmsDb = -16f,
                agcMaxGainDb = 16f,
                enableLimiter = true
            )
        )

        // Feed 1.2 seconds of quiet 800 Hz speech riding on a large 0.35 DC offset.
        var lastMetrics: DspFrameMetrics? = null
        var lastFrame = ShortArray(0)
        for (chunk in 0 until 12) {
            val frame = sinePcm16(rmsDb = -32.0, freqHz = 800.0, sampleCount = 3_200, dcOffset = 0.35)
            lastMetrics = pipeline.processPcm16InPlace(frame)
            lastFrame = frame
        }

        val metrics = lastMetrics!!
        val meanOut = lastFrame.map { it.toDouble() / 32768.0 }.average()
        assertTrue("DC offset should be removed (< 0.01), was $meanOut", abs(meanOut) < 0.01)
        assertTrue("AGC should lift quiet voice > 10 dB, was ${metrics.appliedAgcGainDb}", metrics.appliedAgcGainDb > 10f)
        assertTrue("Output RMS should rise toward -16 dBFS, was ${metrics.outputRmsDb}", metrics.outputRmsDb > -22f)
        assertTrue("Waveform normalized level should be > 0.5, was ${metrics.normalizedLevel}", metrics.normalizedLevel > 0.5f)
    }

    @Test
    fun softLimiterPreventsHardClippingOnLoudTransients() {
        val pipeline = AudioDspPipeline(
            DspConfig(
                sampleRateHz = 32_000,
                enableHighPass = false,
                enableAgc = false,
                enableLimiter = true,
                limiterThreshold = 0.85f,
                limiterCeiling = 0.98f
            )
        )

        val loudFrame = ShortArray(640) { i -> if (i % 2 == 0) Short.MAX_VALUE else (-32767).toShort() }
        val (processed, metrics) = pipeline.processPcm16(loudFrame)

        assertTrue("Expected limiter to engage on full-scale spikes", metrics.limitedSamples == 640)
        val maxSample = processed.maxOf { abs(it.toInt()) }
        val ceilingInt16 = (0.98f * 32767f).roundToInt() + 1
        assertTrue("Max output sample $maxSample must stay <= $ceilingInt16", maxSample <= ceilingInt16)
    }

    @Test
    fun bypassModePreservesSamplesAndMeasuresAccurateRmsDb() {
        val pipeline = AudioDspPipeline(
            DspConfig(
                enableHighPass = false,
                enableAgc = false,
                enableLimiter = false
            )
        )

        // Silence metering
        val silence = ShortArray(320)
        val (_, silenceMetrics) = pipeline.processPcm16(silence)
        assertEquals(AudioDspPipeline.SILENCE_FLOOR_DB, silenceMetrics.outputRmsDb, 0.01f)
        assertEquals(0f, silenceMetrics.normalizedLevel, 0.001f)

        // Full-scale sine RMS is -3.01 dBFS
        val fullScaleSine = sinePcm16(rmsDb = -3.01, freqHz = 1_000.0, sampleCount = 3_200)
        val (bypassed, sineMetrics) = pipeline.processPcm16(fullScaleSine)

        assertEquals(-3.01f, sineMetrics.inputRmsDb, 0.15f)
        assertEquals(-3.01f, sineMetrics.outputRmsDb, 0.15f)
        assertEquals(0f, sineMetrics.appliedAgcGainDb, 0.001f)
        assertEquals(0, sineMetrics.limitedSamples)
        for (i in fullScaleSine.indices) {
            assertTrue(abs(fullScaleSine[i].toInt() - bypassed[i].toInt()) <= 1)
        }
    }

    @Test
    fun cellularCallProfileUsesLinearLiveCaptureAndTwoPassPostHangupMastering() {
        val config = RecorderAppConfig()
        val liveCallCapture = config.toLiveCaptureDspConfig(RecordingSourceType.CELLULAR, sampleRateHz = 32_000)
        assertEquals(false, liveCallCapture.enableAgc)
        assertEquals(true, liveCallCapture.enableHighPass)
        assertEquals(true, liveCallCapture.enableLimiter)

        val masterCfg = config.toCallMasteringConfig(sampleRateHz = 32_000)
        assertEquals(46f, masterCfg.maxGainDb, 0.01f)
        assertEquals(-19.5f, masterCfg.targetSpeechRmsDb, 0.01f)
        assertEquals(true, masterCfg.enableSpectralTiltEq)
        assertEquals(true, masterCfg.enableWienerDenoise)

        val callDsp = config.toDspConfig(RecordingSourceType.CELLULAR, sampleRateHz = 32_000)
        assertEquals(46f, callDsp.agcMaxGainDb, 0.01f)
        assertEquals(-68f, callDsp.agcNoiseGateDb, 0.01f)
        assertEquals(-75f, callDsp.agcNoiseGateCloseDb, 0.01f)
        assertEquals(12f, callDsp.agcGateFloorGainDb, 0.01f)
        assertEquals(350f, callDsp.agcGateHoldMs, 0.01f)
        assertEquals(-18f, callDsp.agcTargetRmsDb, 0.01f)

        val pipeline = AudioDspPipeline(callDsp)

        // 1) Normal -45 dBFS speech converges cleanly to -18 dBFS target
        var lastMetrics: DspFrameMetrics? = null
        for (chunk in 0 until 15) {
            val frame = sinePcm16(rmsDb = -45.0, freqHz = 700.0, sampleCount = 3_200)
            lastMetrics = pipeline.processPcm16InPlace(frame)
        }
        val boosted = lastMetrics!!
        assertTrue(
            "Expected cellular output RMS near -18 dBFS (-21..-16 dB), was ${boosted.outputRmsDb} dBFS",
            boosted.outputRmsDb in -21.0f..-16.0f
        )
        assertTrue("Expected AGC gain >= 25 dB, was ${boosted.appliedAgcGainDb} dB", boosted.appliedAgcGainDb >= 25f)

        // 2) Simulate stationary Galaxy S23 MODE_IN_CALL speech alternating between -58 dBFS vowels
        // and -70 dBFS soft syllables every 100 ms: gain must stay locked near +36 dB with zero gate slam.
        pipeline.reset()
        for (chunk in 0 until 12) {
            pipeline.processPcm16InPlace(sinePcm16(rmsDb = -58.0, freqHz = 520.0, sampleCount = 3_200))
        }
        for (syllable in 0 until 8) {
            val inDb = if (syllable % 2 == 0) -70.0 else -59.0
            val m = pipeline.processPcm16InPlace(sinePcm16(rmsDb = inDb, freqHz = 520.0, sampleCount = 3_200))
            assertTrue(
                "Syllable $syllable ($inDb dBFS) must not slam off AGC boost; gain was ${m.appliedAgcGainDb} dB, out=${m.outputRmsDb} dBFS",
                m.appliedAgcGainDb >= 32.0f && m.outputRmsDb >= -38.0f
            )
        }

        // 3) Sudden loud near-end voice (-6 dBFS) must be bounded cleanly below -0.9 dBFS ceiling
        val loudNearEnd = sinePcm16(rmsDb = -6.0, freqHz = 500.0, sampleCount = 3_200)
        val (processedNearEnd, _) = pipeline.processPcm16(loudNearEnd)
        val maxAbs = processedNearEnd.maxOf { abs(it.toInt()) }
        val ceilingInt16 = (0.89f * 32767f).roundToInt() + 2
        assertTrue("Near-end transient $maxAbs must stay <= $ceilingInt16", maxAbs <= ceilingInt16)
    }

    @Test
    fun cellularCallProfileHoldsHardwareSilenceAtRestingFloorAndPreservesMemoProfile() {
        val config = RecorderAppConfig()
        val memoDsp = config.toLiveCaptureDspConfig(RecordingSourceType.VOICE_MEMO, sampleRateHz = 32_000)
        assertEquals(true, memoDsp.enableAgc)
        assertEquals(14f, memoDsp.agcMaxGainDb, 0.01f)
        assertEquals(-48f, memoDsp.agcNoiseGateDb, 0.01f)
        assertEquals(0f, memoDsp.agcGateFloorGainDb, 0.01f)
        assertEquals(0f, memoDsp.agcGateHoldMs, 0.01f)

        // Galaxy S23 MODE_IN_CALL true hardware silence floor (~ -82 dBFS) must stay at +12 dB resting floor (~ -70 dBFS out)
        val callPipeline = AudioDspPipeline(config.toDspConfig(RecordingSourceType.CELLULAR, sampleRateHz = 32_000))
        var metrics: DspFrameMetrics? = null
        for (chunk in 0 until 10) {
            val floorNoise = sinePcm16(rmsDb = -82.0, freqHz = 400.0, sampleCount = 3_200)
            metrics = callPipeline.processPcm16InPlace(floorNoise)
        }
        val m = metrics!!
        assertEquals(12f, m.appliedAgcGainDb, 0.5f)
        assertTrue("Hardware silence output must remain quiet (<= -67 dBFS), was ${m.outputRmsDb}", m.outputRmsDb <= -67f)
    }

    @Test
    fun legacyCallAgcDefaultsAutoMigrateTo46DbWhilePreservingCustomOverrides() {
        val tempDir = Files.createTempDirectory("aim_call_agc_mig").toFile()
        try {
            val legacyV1File = tempDir.resolve("legacy_v1.json")
            legacyV1File.writeText(
                """{"ui_theme":"emerald","call_agc_max_gain_db":28}""",
                StandardCharsets.UTF_8
            )
            val migratedV1 = RecordingSettingsStore(legacyV1File).load()
            assertEquals(46, migratedV1.callAgcMaxGainDb)
            assertEquals(4, migratedV1.callAgcProfileVersion)

            val legacyV3File = tempDir.resolve("legacy_v3.json")
            legacyV3File.writeText(
                """{"ui_theme":"emerald","call_agc_max_gain_db":36,"call_agc_profile_version":3}""",
                StandardCharsets.UTF_8
            )
            val migratedV3 = RecordingSettingsStore(legacyV3File).load()
            assertEquals(46, migratedV3.callAgcMaxGainDb)
            assertEquals(4, migratedV3.callAgcProfileVersion)

            // If user explicitly chooses 28 dB AFTER v4 migration, it must be respected on reload.
            val userExplicit28 = migratedV3.copy(callAgcMaxGainDb = 28)
            RecordingSettingsStore(legacyV3File).save(userExplicit28)
            assertEquals(28, RecordingSettingsStore(legacyV3File).load().callAgcMaxGainDb)

            // Legacy custom override (e.g. 22 dB) must not be clobbered during upgrade.
            val legacyCustomFile = tempDir.resolve("legacy_custom.json")
            legacyCustomFile.writeText(
                """{"ui_theme":"emerald","call_agc_max_gain_db":22}""",
                StandardCharsets.UTF_8
            )
            val migratedCustom = RecordingSettingsStore(legacyCustomFile).load()
            assertEquals(22, migratedCustom.callAgcMaxGainDb)
            assertEquals(4, migratedCustom.callAgcProfileVersion)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
