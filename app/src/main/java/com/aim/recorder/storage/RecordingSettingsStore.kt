package com.aim.recorder.storage

import com.aim.recorder.calibration.AudioSourceCandidate
import com.aim.recorder.capture.RecordingRulesConfig
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.capture.RuleFilterMode
import com.aim.recorder.capture.ShakeSensitivity
import com.aim.recorder.dsp.CallMasteringConfig
import com.aim.recorder.dsp.DspConfig
import com.aim.recorder.dsp.PreRollRingBuffer
import com.aim.recorder.dsp.SilenceSkipVadConfig
import com.aim.recorder.security.NoOpSecretProtector
import com.aim.recorder.security.SecretProtector
import com.aim.recorder.security.SyncDestinationType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets

enum class InputDevicePreference(
    val key: String,
    val label: String
) {
    AUTO("auto", "Auto (Best)"),
    BUILTIN_MIC("builtin", "Built-in Mic"),
    USB_EXTERNAL("usb", "USB-C Mic"),
    BLUETOOTH_HFP("bluetooth", "Bluetooth Mic");

    companion object {
        fun fromKey(key: String?): InputDevicePreference {
            return entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: AUTO
        }
    }
}

@Serializable
data class RecorderAppConfig(
    @SerialName("ui_theme") val uiTheme: String = "emerald",
    @SerialName("auto_record_cellular") val autoRecordCellular: Boolean = true,
    @SerialName("auto_record_voip") val autoRecordVoip: Boolean = true,
    @SerialName("codec_id") val codecId: String = AudioCodecProfile.DEFAULT.id,
    @SerialName("audio_source") val audioSource: String = AudioSourceCandidate.VOICE_RECOGNITION.wireName,
    @SerialName("enable_high_pass") val enableHighPass: Boolean = true,
    @SerialName("enable_agc") val enableAgc: Boolean = true,
    @SerialName("agc_max_gain_db") val agcMaxGainDb: Int = 14,
    @SerialName("call_agc_max_gain_db") val callAgcMaxGainDb: Int = 46,
    @SerialName("call_agc_profile_version") val callAgcProfileVersion: Int = 4,
    @SerialName("enable_limiter") val enableLimiter: Boolean = true,
    @SerialName("min_duration_ms") val minDurationMs: Long = 3_000L,
    @SerialName("record_unknown_numbers") val recordUnknownNumbers: Boolean = true,
    @SerialName("filter_mode") val filterMode: String = RuleFilterMode.RECORD_ALL.name,
    @SerialName("allowlist_numbers") val allowlistNumbers: List<String> = emptyList(),
    @SerialName("blocklist_numbers") val blocklistNumbers: List<String> = emptyList(),
    @SerialName("pre_roll_duration_sec") val preRollDurationSec: Int = PreRollRingBuffer.DEFAULT_DURATION_SECONDS,
    @SerialName("shake_to_mark_enabled") val shakeToMarkEnabled: Boolean = true,
    @SerialName("shake_sensitivity") val shakeSensitivity: String = ShakeSensitivity.BALANCED.key,
    @SerialName("automation_api_enabled") val automationApiEnabled: Boolean = false,
    @SerialName("automation_api_token") val automationApiToken: String = "",
    @SerialName("opt_in_geotagging") val optInGeotagging: Boolean = false,
    @SerialName("silence_skip_enabled") val silenceSkipEnabled: Boolean = false,
    @SerialName("silence_threshold_db") val silenceThresholdDb: Int = SilenceSkipVadConfig.DEFAULT_THRESHOLD_DB.toInt(),
    @SerialName("input_device_preference") val inputDevicePreference: String = InputDevicePreference.AUTO.key,
    @SerialName("app_biometric_lock_enabled") val appBiometricLockEnabled: Boolean = false,
    @SerialName("sync_vault_recordings") val syncVaultRecordings: Boolean = false,
    @SerialName("provenance_chain_enabled") val provenanceChainEnabled: Boolean = true,
    @SerialName("standalone_sync_type") val standaloneSyncType: String = SyncDestinationType.NONE.key,
    @SerialName("standalone_sync_url") val standaloneSyncUrl: String = "",
    @SerialName("standalone_sync_bucket") val standaloneSyncBucket: String = "",
    @SerialName("standalone_sync_region") val standaloneSyncRegion: String = "auto",
    @SerialName("standalone_sync_username") val standaloneSyncUsername: String = "",
    @SerialName("standalone_sync_secret") val standaloneSyncSecret: String = "",
    @SerialName("standalone_sync_encrypt_enabled") val standaloneSyncEncryptEnabled: Boolean = true,
    @SerialName("standalone_sync_passphrase") val standaloneSyncPassphrase: String = "",
    @SerialName("wear_companion_bridge_enabled") val wearCompanionBridgeEnabled: Boolean = false,
    @SerialName("group_feed_by_date") val groupFeedByDate: Boolean = true
) {
    fun resolvedCodec(): AudioCodecProfile = AudioCodecProfile.fromId(codecId)

    fun resolvedPreRollDurationSec(): Int = PreRollRingBuffer.sanitizeDurationSeconds(preRollDurationSec)

    fun resolvedShakeSensitivity(): ShakeSensitivity = ShakeSensitivity.fromKey(shakeSensitivity)

    fun resolvedInputDevicePreference(): InputDevicePreference = InputDevicePreference.fromKey(inputDevicePreference)

    fun resolvedSilenceThresholdDb(): Float = silenceThresholdDb.coerceIn(-60, -20).toFloat()

    fun resolvedStandaloneSyncType(): SyncDestinationType = SyncDestinationType.fromKey(standaloneSyncType)

    fun resolvedAudioSource(): AudioSourceCandidate =
        AudioSourceCandidate.entries.firstOrNull {
            it.wireName.equals(audioSource, ignoreCase = true)
        } ?: AudioSourceCandidate.VOICE_RECOGNITION

    fun effectiveAgcMaxGainDb(sourceType: RecordingSourceType): Int {
        return when (sourceType) {
            RecordingSourceType.CELLULAR,
            RecordingSourceType.VOIP -> callAgcMaxGainDb.coerceIn(14, 50)

            RecordingSourceType.VOICE_MEMO -> agcMaxGainDb.coerceIn(6, 20)
        }
    }

    /**
     * Live real-time capture DSP configuration:
     * - Cellular & VoIP calls capture clean linear audio (80 Hz HPF + 0.98 safety ceiling, ZERO live AGC)
     *   to a crash-safe disk spool so [com.aim.recorder.dsp.TwoPassCallMasterer] can master the full
     *   conversation with lookahead at hangup.
     * - Field Voice Memos apply the #1-ranked instant real-time Studio profile.
     */
    fun toLiveCaptureDspConfig(
        sourceType: RecordingSourceType = RecordingSourceType.VOICE_MEMO,
        sampleRateHz: Int = resolvedCodec().defaultSampleRateHz
    ): DspConfig {
        return when (sourceType) {
            RecordingSourceType.CELLULAR,
            RecordingSourceType.VOIP -> DspConfig(
                sampleRateHz = sampleRateHz,
                enableHighPass = enableHighPass,
                highPassCutoffHz = 80.0,
                enableAgc = false,
                enableLimiter = true,
                limiterThreshold = 0.88f,
                limiterCeiling = 0.98f
            )

            RecordingSourceType.VOICE_MEMO -> toDspConfig(sourceType, sampleRateHz)
        }
    }

    fun toCallMasteringConfig(
        sampleRateHz: Int = resolvedCodec().defaultSampleRateHz
    ): CallMasteringConfig {
        return CallMasteringConfig(
            sampleRateHz = sampleRateHz,
            targetSpeechRmsDb = -19.5f,
            minGainDb = -6f,
            maxGainDb = callAgcMaxGainDb.coerceIn(14, 50).toFloat(),
            enableSpectralTiltEq = true,
            enableWienerDenoise = true,
            limiterThreshold = if (enableLimiter) 0.72f else 0.98f,
            limiterCeiling = if (enableLimiter) 0.89f else 0.999f
        )
    }

    fun toDspConfig(
        sourceType: RecordingSourceType = RecordingSourceType.VOICE_MEMO,
        sampleRateHz: Int = resolvedCodec().defaultSampleRateHz
    ): DspConfig {
        return when (sourceType) {
            RecordingSourceType.CELLULAR,
            RecordingSourceType.VOIP -> DspConfig(
                sampleRateHz = sampleRateHz,
                enableHighPass = enableHighPass,
                highPassCutoffHz = 80.0,
                enableAgc = enableAgc,
                agcTargetRmsDb = -18f,
                agcMaxGainDb = callAgcMaxGainDb.coerceIn(14, 50).toFloat(),
                agcNoiseGateDb = -68f,
                agcNoiseGateCloseDb = -75f,
                agcGateFloorGainDb = 12f,
                agcGateHoldMs = 350f,
                agcGateReleaseMs = 260f,
                agcAttackMs = 12f,
                agcReleaseMs = 280f,
                agcRmsWindowMs = 45f,
                enableLimiter = enableLimiter,
                limiterThreshold = 0.72f,
                limiterCeiling = 0.89f
            )

            RecordingSourceType.VOICE_MEMO -> DspConfig(
                sampleRateHz = sampleRateHz,
                enableHighPass = enableHighPass,
                highPassCutoffHz = 80.0,
                enableAgc = enableAgc,
                agcTargetRmsDb = -16f,
                agcMaxGainDb = agcMaxGainDb.coerceIn(6, 20).toFloat(),
                agcNoiseGateDb = -48f,
                agcAttackMs = 5f,
                agcReleaseMs = 250f,
                enableLimiter = enableLimiter,
                limiterThreshold = 0.85f,
                limiterCeiling = 0.98f
            )
        }
    }

    fun toRulesConfig(): RecordingRulesConfig {
        val parsedMode = RuleFilterMode.entries.firstOrNull {
            it.name.equals(filterMode, ignoreCase = true)
        } ?: RuleFilterMode.RECORD_ALL

        return RecordingRulesConfig(
            recordCellular = autoRecordCellular,
            recordVoip = autoRecordVoip,
            filterMode = parsedMode,
            allowlistNumbers = allowlistNumbers.toSet(),
            blocklistNumbers = blocklistNumbers.toSet(),
            recordUnknownNumbers = recordUnknownNumbers,
            minDurationMs = minDurationMs.coerceAtLeast(0L)
        )
    }
}

/**
 * Pure-JVM atomic JSON configuration store for A.I.M. Recorder preferences.
 *
 * When a non-passthrough [SecretProtector] (such as Android Keystore AES-256-GCM) is provided,
 * sensitive sync credentials (`standalone_sync_secret` and `standalone_sync_passphrase`) are
 * encrypted at rest under `aimks1:` envelopes and any legacy plaintext fields on disk are
 * transparently migrated on first load.
 */
class RecordingSettingsStore(
    private val configFile: File,
    private val secretProtector: SecretProtector = NoOpSecretProtector
) {

    fun load(): RecorderAppConfig {
        if (!configFile.exists()) return RecorderAppConfig()
        val rawText = runCatching { configFile.readText(StandardCharsets.UTF_8) }.getOrNull()
            ?: return RecorderAppConfig()
        val decoded = runCatching {
            json.decodeFromString(RecorderAppConfig.serializer(), rawText)
        }.getOrDefault(RecorderAppConfig())

        val lacksCallAgcVersionKey = !rawText.contains("\"call_agc_profile_version\"")
        val needsCallAgcMigration = lacksCallAgcVersionKey || decoded.callAgcProfileVersion < 4
        val raw = if (needsCallAgcMigration) {
            val isLegacyDefault = (lacksCallAgcVersionKey && decoded.callAgcMaxGainDb == 28) ||
                (!lacksCallAgcVersionKey && decoded.callAgcProfileVersion <= 1 && decoded.callAgcMaxGainDb == 28) ||
                (!lacksCallAgcVersionKey && decoded.callAgcProfileVersion == 2 && decoded.callAgcMaxGainDb == 34) ||
                (!lacksCallAgcVersionKey && decoded.callAgcProfileVersion == 3 && decoded.callAgcMaxGainDb == 36)
            decoded.copy(
                callAgcMaxGainDb = if (isLegacyDefault) 46 else decoded.callAgcMaxGainDb,
                callAgcProfileVersion = 4
            )
        } else {
            decoded
        }

        if (secretProtector === NoOpSecretProtector) {
            if (needsCallAgcMigration) {
                runCatching { save(raw) }
            }
            return raw
        }

        val needsSecretMigration =
            (raw.standaloneSyncSecret.isNotEmpty() && !SecretProtector.isProtectedValue(raw.standaloneSyncSecret)) ||
                (raw.standaloneSyncPassphrase.isNotEmpty() && !SecretProtector.isProtectedValue(raw.standaloneSyncPassphrase)) ||
                (raw.automationApiToken.isNotEmpty() && !SecretProtector.isProtectedValue(raw.automationApiToken))

        val unsealedSecret = runCatching { secretProtector.unprotect(raw.standaloneSyncSecret) }.getOrDefault("")
        val unsealedPassphrase = runCatching { secretProtector.unprotect(raw.standaloneSyncPassphrase) }.getOrDefault("")
        val unsealedAutoToken = runCatching { secretProtector.unprotect(raw.automationApiToken) }.getOrDefault("")
        val resolved = raw.copy(
            standaloneSyncSecret = unsealedSecret,
            standaloneSyncPassphrase = unsealedPassphrase,
            automationApiToken = unsealedAutoToken
        )

        if (needsCallAgcMigration || needsSecretMigration) {
            runCatching { save(resolved) }
        }
        return resolved
    }

    fun save(config: RecorderAppConfig) {
        val diskConfig = if (secretProtector === NoOpSecretProtector) {
            config
        } else {
            config.copy(
                standaloneSyncSecret = secretProtector.protect(config.standaloneSyncSecret),
                standaloneSyncPassphrase = secretProtector.protect(config.standaloneSyncPassphrase),
                automationApiToken = secretProtector.protect(config.automationApiToken)
            )
        }
        val parent = configFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(parent ?: File("."), "${configFile.name}.tmp")
        tmp.writeText(json.encodeToString(diskConfig), StandardCharsets.UTF_8)
        if (configFile.exists() && !tmp.renameTo(configFile)) {
            if (!configFile.delete() || !tmp.renameTo(configFile)) {
                tmp.copyTo(configFile, overwrite = true)
                tmp.delete()
            }
        } else if (!configFile.exists() && !tmp.renameTo(configFile)) {
            tmp.copyTo(configFile, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        const val CONFIG_FILE_NAME = "aim_recorder_config.json"

        private val json = Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}
