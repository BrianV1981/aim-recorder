package com.aim.recorder.storage

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.FileInputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Locked audio codec profiles for A.I.M. Recorder.
 * Default is AAC-LC (.m4a) at 48 kbps / 32 kHz mono for Whisper & diarization clarity.
 */
enum class AudioCodecProfile(
    val id: String,
    val extension: String,
    val mimeType: String,
    val defaultBitrateBps: Int,
    val defaultSampleRateHz: Int,
    val displayLabel: String
) {
    AAC_M4A(
        id = "aac_m4a",
        extension = "m4a",
        mimeType = "audio/mp4",
        defaultBitrateBps = 48_000,
        defaultSampleRateHz = 32_000,
        displayLabel = "AAC-LC (.m4a)"
    ),
    OPUS_OGG(
        id = "opus_ogg",
        extension = "ogg",
        mimeType = "audio/ogg",
        defaultBitrateBps = 24_000,
        defaultSampleRateHz = 48_000,
        displayLabel = "Opus (.ogg)"
    ),
    FLAC_LOSSLESS(
        id = "flac_lossless",
        extension = "flac",
        mimeType = "audio/flac",
        defaultBitrateBps = 512_000,
        defaultSampleRateHz = 32_000,
        displayLabel = "FLAC Lossless (.flac)"
    ),
    AMR_COMPAT(
        id = "amr",
        extension = "amr",
        mimeType = "audio/amr",
        defaultBitrateBps = 12_200,
        defaultSampleRateHz = 8_000,
        displayLabel = "AMR-NB (.amr)"
    );

    companion object {
        val DEFAULT: AudioCodecProfile = AAC_M4A

        fun fromId(id: String?): AudioCodecProfile {
            return entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: DEFAULT
        }
    }
}

@Serializable
data class RecordingLocation(
    @SerialName("lat") val lat: Double,
    @SerialName("lon") val lon: Double,
    @SerialName("accuracy_m") val accuracyM: Float? = null,
    @SerialName("label") val label: String? = null
) {
    init {
        require(lat in -90.0..90.0) { "lat out of range: $lat" }
        require(lon in -180.0..180.0) { "lon out of range: $lon" }
    }
}

@Serializable
data class ProvenanceSeal(
    @SerialName("chain_seq") val chainSeq: Long,
    @SerialName("prev_sha256") val prevSha256: String,
    @SerialName("chain_hash") val chainHash: String
) {
    init {
        require(chainSeq >= 1L) { "chainSeq must be >= 1, was $chainSeq" }
    }
}

@Serializable
data class RecordingBookmark(
    @SerialName("offset_ms") val offsetMs: Long,
    @SerialName("label") val label: String,
    @SerialName("created_at_iso") val createdAtIso: String? = null,
    @SerialName("attachment") val attachment: String? = null
) {
    init {
        require(offsetMs >= 0L) { "offsetMs must be >= 0, was $offsetMs" }
    }
}

/**
 * Schema v2 sidecar metadata written atomically into .props JSON files alongside each recording.
 *
 * Includes native A.I.M. Recorder v2 fields plus optional TalkerACR-compatible aliases
 * (phone, incoming, timestamp) so sibling aim-mobile-backup and aim-calendar parsers
 * ingest recordings seamlessly with zero lock-in.
 */
@Serializable
data class SidecarMetadataV2(
    @SerialName("schema_version") val schemaVersion: String = SCHEMA_VERSION_V2,
    @SerialName("recorder") val recorder: String = RECORDER_ID,
    @SerialName("recorder_version") val recorderVersion: String = RECORDER_VERSION,
    @SerialName("source_type") val sourceType: String,
    @SerialName("direction") val direction: String,
    @SerialName("phone_number") val phoneNumber: String? = null,
    @SerialName("contact_name") val contactName: String? = null,
    @SerialName("voip_app") val voipApp: String? = null,
    @SerialName("started_at_iso") val startedAtIso: String,
    @SerialName("duration_ms") val durationMs: Long,
    @SerialName("codec") val codec: String = AudioCodecProfile.DEFAULT.id,
    @SerialName("bitrate_bps") val bitrateBps: Int = AudioCodecProfile.DEFAULT.defaultBitrateBps,
    @SerialName("sample_rate_hz") val sampleRateHz: Int = AudioCodecProfile.DEFAULT.defaultSampleRateHz,
    @SerialName("audio_source") val audioSource: String = "VOICE_RECOGNITION",
    @SerialName("dsp_agc_db") val dspAgcDb: Int = 14,
    @SerialName("sha256") val sha256: String,
    @SerialName("location") val location: RecordingLocation? = null,
    @SerialName("vault_locked") val vaultLocked: Boolean = false,
    @SerialName("provenance") val provenance: ProvenanceSeal? = null,
    @SerialName("derived_from_sha256") val derivedFromSha256: String? = null,
    @SerialName("bookmarks") val bookmarks: List<RecordingBookmark> = emptyList(),
    @SerialName("notes") val notes: String = "",
    // Optional TalkerACR-compatible aliases for zero-friction cross-parser interoperability
    @SerialName("phone") val talkerPhone: String? = phoneNumber,
    @SerialName("incoming") val talkerIncoming: Boolean? = when (direction.lowercase(Locale.US)) {
        "incoming" -> true
        "outgoing" -> false
        else -> null
    },
    @SerialName("timestamp") val talkerTimestampMs: Long? = null
) {
    init {
        require(durationMs >= 0L) { "durationMs must be >= 0, was $durationMs" }
        require(bitrateBps > 0) { "bitrateBps must be > 0, was $bitrateBps" }
        require(sampleRateHz > 0) { "sampleRateHz must be > 0, was $sampleRateHz" }
        require(SHA256_HEX_REGEX.matches(sha256)) {
            "sha256 must be a 64-character lowercase hex digest, was '$sha256'"
        }
    }

    fun withBookmark(
        offsetMs: Long,
        label: String,
        createdAtIso: String? = null,
        attachment: String? = null
    ): SidecarMetadataV2 {
        val updated = (bookmarks + RecordingBookmark(offsetMs, label.trim(), createdAtIso, attachment))
            .sortedBy { it.offsetMs }
        val nextSchema = if (attachment != null || location != null) SCHEMA_VERSION_V2_1 else schemaVersion
        return copy(schemaVersion = nextSchema, bookmarks = updated)
    }

    companion object {
        const val SCHEMA_VERSION_V2 = "2.0"
        const val SCHEMA_VERSION_V2_1 = "2.1"
        const val RECORDER_ID = "aim-recorder"
        const val RECORDER_VERSION = "1.1.0"
        private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
    }
}

/**
 * Pure-JVM storage contract, filename builder, atomic sidecar writer, and JSON codec.
 */
object SidecarStorageContract {
    const val CANONICAL_RELATIVE_DIR = "Documents/AIMRecorder/All"
    const val PROPS_DIR_NAME = ".props"
    const val PROPS_MEDIA_DIR_NAME = "media"

    @OptIn(ExperimentalSerializationApi::class)
    val json: Json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    fun formatUtcIsoTimestamp(epochMs: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return sdf.format(Date(epochMs))
    }

    fun formatFileTimestamp(epochMs: Long): String {
        val sdf = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return sdf.format(Date(epochMs))
    }

    fun buildCellularFileName(
        startedAtEpochMs: Long,
        phoneNumber: String?,
        codec: AudioCodecProfile = AudioCodecProfile.DEFAULT
    ): String {
        val ts = formatFileTimestamp(startedAtEpochMs)
        val token = sanitizeFileToken(phoneNumber, fallback = "unknown")
        return "phone_${ts}_${token}.${codec.extension}"
    }

    fun buildVoipFileName(
        startedAtEpochMs: Long,
        voipApp: String?,
        contactOrHandle: String?,
        codec: AudioCodecProfile = AudioCodecProfile.DEFAULT
    ): String {
        val ts = formatFileTimestamp(startedAtEpochMs)
        val appToken = sanitizeFileToken(voipApp, fallback = "voip").lowercase(Locale.US)
        val contactToken = sanitizeFileToken(contactOrHandle, fallback = "unknown")
        return "voip_${appToken}_${ts}_${contactToken}.${codec.extension}"
    }

    fun buildMemoFileName(
        startedAtEpochMs: Long,
        slug: String?,
        codec: AudioCodecProfile = AudioCodecProfile.DEFAULT
    ): String {
        val ts = formatFileTimestamp(startedAtEpochMs)
        val slugToken = sanitizeFileToken(slug, fallback = "memo").lowercase(Locale.US)
        return "memo_${ts}_${slugToken}.${codec.extension}"
    }

    fun sidecarFileForAudio(audioFile: File): File {
        val parent = audioFile.parentFile ?: File(".")
        val propsDir = File(parent, PROPS_DIR_NAME)
        val stem = audioFile.nameWithoutExtension
        return File(propsDir, "$stem.json")
    }

    fun bookmarkMediaFileForAudio(audioFile: File, offsetMs: Long, extension: String = "jpg"): File {
        val parent = audioFile.parentFile ?: File(".")
        val mediaDir = File(File(parent, PROPS_DIR_NAME), PROPS_MEDIA_DIR_NAME)
        val stem = audioFile.nameWithoutExtension
        val safeOffset = offsetMs.coerceAtLeast(0L)
        val cleanExt = extension.lowercase(Locale.US).ifBlank { "jpg" }
        return File(mediaDir, "${stem}_${safeOffset}.$cleanExt")
    }

    fun relativeAttachmentPath(audioFile: File, mediaFile: File): String {
        return "$PROPS_DIR_NAME/$PROPS_MEDIA_DIR_NAME/${mediaFile.name}"
    }

    fun resolveAttachmentFile(audioFile: File, relativeAttachment: String?): File? {
        if (relativeAttachment.isNullOrBlank()) return null
        val normalized = relativeAttachment.replace('\\', '/').trimStart('/')
        if (normalized.contains("..")) return null
        val parent = audioFile.parentFile ?: return null
        return File(parent, normalized)
    }

    fun encodeToJson(metadata: SidecarMetadataV2): String = json.encodeToString(metadata)

    /**
     * Parses native Schema v2 JSON or degrades gracefully to parse legacy TalkerACR props JSON.
     */
    fun decodeFromJson(rawJson: String): SidecarMetadataV2 {
        val root = json.parseToJsonElement(rawJson) as? JsonObject
            ?: throw IllegalArgumentException("Sidecar JSON must be an object")

        if (root.containsKey("schema_version") && root.containsKey("sha256")) {
            return json.decodeFromString(SidecarMetadataV2.serializer(), rawJson)
        }

        // Legacy TalkerACR sidecar compatibility fallback
        val phone = root["phone"]?.jsonPrimitive?.contentOrNull
            ?: root["phone_number"]?.jsonPrimitive?.contentOrNull
        val contact = root["name"]?.jsonPrimitive?.contentOrNull
            ?: root["contact_name"]?.jsonPrimitive?.contentOrNull
        val incoming = root["incoming"]?.jsonPrimitive?.booleanOrNull
        val direction = when (incoming) {
            true -> "incoming"
            false -> "outgoing"
            null -> root["direction"]?.jsonPrimitive?.contentOrNull ?: "unknown"
        }
        val timestampMs = root["timestamp"]?.jsonPrimitive?.longOrNull
            ?: root["start_time"]?.jsonPrimitive?.longOrNull
            ?: 0L
        val durationMs = root["duration_ms"]?.jsonPrimitive?.longOrNull
            ?: root["duration"]?.jsonPrimitive?.longOrNull
            ?: 0L
        val startedIso = root["started_at_iso"]?.jsonPrimitive?.contentOrNull
            ?: formatUtcIsoTimestamp(timestampMs)

        return SidecarMetadataV2(
            schemaVersion = "1.0-talker-compat",
            recorder = root["recorder"]?.jsonPrimitive?.contentOrNull ?: "talker-acr",
            recorderVersion = root["recorder_version"]?.jsonPrimitive?.contentOrNull ?: "legacy",
            sourceType = root["source_type"]?.jsonPrimitive?.contentOrNull ?: "cellular",
            direction = direction,
            phoneNumber = phone,
            contactName = contact,
            startedAtIso = startedIso,
            durationMs = durationMs.coerceAtLeast(0L),
            codec = AudioCodecProfile.AMR_COMPAT.id,
            bitrateBps = AudioCodecProfile.AMR_COMPAT.defaultBitrateBps,
            sampleRateHz = AudioCodecProfile.AMR_COMPAT.defaultSampleRateHz,
            audioSource = root["audio_source"]?.jsonPrimitive?.contentOrNull ?: "LEGACY",
            dspAgcDb = 0,
            sha256 = "0".repeat(64),
            notes = root["notes"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            talkerPhone = phone,
            talkerIncoming = incoming,
            talkerTimestampMs = timestampMs.takeIf { it > 0L }
        )
    }

    /**
     * Writes sidecar JSON atomically via sibling temporary file + rename so external sync engines
     * (like aim-mobile-backup) never observe a half-written JSON document.
     */
    fun writeSidecarAtomically(targetFile: File, metadata: SidecarMetadataV2) {
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val payload = encodeToJson(metadata)
        val tmpFile = File(parent ?: File("."), "${targetFile.name}.tmp")
        tmpFile.writeText(payload, StandardCharsets.UTF_8)

        if (targetFile.exists() && !tmpFile.renameTo(targetFile)) {
            if (!targetFile.delete() || !tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
        } else if (!targetFile.exists() && !tmpFile.renameTo(targetFile)) {
            tmpFile.copyTo(targetFile, overwrite = true)
            tmpFile.delete()
        }
    }

    fun readSidecar(file: File): SidecarMetadataV2 {
        return decodeFromJson(file.readText(StandardCharsets.UTF_8))
    }

    fun computeSha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(Locale.US, it) }
    }

    fun computeSha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }

    fun sanitizeFileToken(raw: String?, fallback: String = "unknown"): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return fallback
        val sanitized = trimmed
            .replace(Regex("[^A-Za-z0-9+_-]+"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .take(48)
        return if (sanitized.isEmpty() || sanitized == "." || sanitized == "..") fallback else sanitized
    }
}
