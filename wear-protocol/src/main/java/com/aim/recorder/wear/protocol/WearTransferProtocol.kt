package com.aim.recorder.wear.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.CRC32

@Serializable
enum class WearRemoteCommand {
    PAUSE_OR_RESUME,
    ADD_BOOKMARK,
    STOP_RECORDING,
    REQUEST_TELEMETRY
}

@Serializable
data class WearRemoteCommandPayload(
    @SerialName("command") val command: WearRemoteCommand,
    @SerialName("label") val label: String? = null
)

@Serializable
data class WearTelemetrySnapshot(
    @SerialName("status") val status: String,
    @SerialName("peer_label") val peerLabel: String = "",
    @SerialName("elapsed_ms") val elapsedMs: Long = 0L,
    @SerialName("bookmark_count") val bookmarkCount: Int = 0,
    @SerialName("updated_at_epoch_ms") val updatedAtEpochMs: Long = 0L
)

@Serializable
data class WearBookmarkDto(
    @SerialName("offset_ms") val offsetMs: Long,
    @SerialName("label") val label: String,
    @SerialName("created_at_iso") val createdAtIso: String? = null
)

@Serializable
data class WearMemoManifest(
    @SerialName("transfer_id") val transferId: String,
    @SerialName("watch_device_name") val watchDeviceName: String = "Wear OS Watch",
    @SerialName("started_at_epoch_ms") val startedAtEpochMs: Long,
    @SerialName("duration_ms") val durationMs: Long,
    @SerialName("sample_rate_hz") val sampleRateHz: Int = 32_000,
    @SerialName("bitrate_bps") val bitrateBps: Int = 48_000,
    @SerialName("codec_id") val codecId: String = "aac_m4a",
    @SerialName("audio_sha256") val audioSha256: String,
    @SerialName("total_bytes") val totalBytes: Long,
    @SerialName("bookmarks") val bookmarks: List<WearBookmarkDto> = emptyList()
)

@Serializable
data class WearMemoAck(
    @SerialName("transfer_id") val transferId: String,
    @SerialName("accepted") val accepted: Boolean,
    @SerialName("duplicate") val duplicate: Boolean = false,
    @SerialName("reason") val reason: String = "ok"
)

data class WearFrame(
    val type: Byte,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WearFrame) return false
        return type == other.type && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int = 31 * type.hashCode() + payload.contentHashCode()
}

data class WearMemoChunk(
    val seq: Int,
    val data: ByteArray
)

/**
 * Pure-JVM length-prefixed, CRC-32 authenticated wire protocol shared by both :app (phone)
 * and :wear (Galaxy Watch / Pixel Watch) over FOSS Bluetooth RFCOMM with zero Play Services.
 *
 * Frame layout:
 *   [0..3]  MAGIC ("AIMW", 4 bytes)
 *   [4]     frameType (1 byte)
 *   [5..8]  payloadLength (big-endian int32, 0..MAX_FRAME_PAYLOAD_BYTES)
 *   [9..9+N-1] payload bytes
 *   [9+N..12+N] CRC-32 over (frameType + payloadLength + payloadBytes)
 */
object WearTransferProtocol {
    val SERVICE_UUID: UUID = UUID.fromString("7e9b5c40-2a61-4d8e-9b10-5f3c8a2e0401")
    const val SERVICE_NAME: String = "AIMRecorderWear"

    const val TYPE_TELEMETRY_SNAPSHOT: Byte = 1
    const val TYPE_REMOTE_COMMAND: Byte = 2
    const val TYPE_MEMO_MANIFEST: Byte = 3
    const val TYPE_MEMO_CHUNK: Byte = 4
    const val TYPE_MEMO_COMMIT: Byte = 5
    const val TYPE_MEMO_ACK: Byte = 6

    const val DEFAULT_CHUNK_SIZE_BYTES: Int = 16_384
    const val MAX_FRAME_PAYLOAD_BYTES: Int = 262_144

    private val MAGIC = byteArrayOf('A'.code.toByte(), 'I'.code.toByte(), 'M'.code.toByte(), 'W'.code.toByte())

    val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun writeFrame(out: OutputStream, frame: WearFrame) {
        require(frame.payload.size <= MAX_FRAME_PAYLOAD_BYTES) {
            "Frame payload exceeds maximum: ${frame.payload.size}"
        }
        val crc = computeFrameCrc(frame.type, frame.payload)
        val dos = DataOutputStream(out)
        dos.write(MAGIC)
        dos.writeByte(frame.type.toInt())
        dos.writeInt(frame.payload.size)
        dos.write(frame.payload)
        dos.writeInt(crc)
        dos.flush()
    }

    fun readFrame(input: InputStream): WearFrame? {
        val dis = DataInputStream(input)
        val magic = ByteArray(4)
        val firstByte = input.read()
        if (firstByte == -1) return null
        magic[0] = firstByte.toByte()
        try {
            dis.readFully(magic, 1, 3)
        } catch (_: EOFException) {
            return null
        }
        if (!magic.contentEquals(MAGIC)) {
            throw IllegalStateException("Invalid WearTransferProtocol magic header")
        }

        val type = dis.readByte()
        val length = dis.readInt()
        if (length < 0 || length > MAX_FRAME_PAYLOAD_BYTES) {
            throw IllegalStateException("Invalid frame payload length: $length")
        }
        val payload = ByteArray(length)
        dis.readFully(payload)
        val expectedCrc = dis.readInt()
        val actualCrc = computeFrameCrc(type, payload)
        if (expectedCrc != actualCrc) {
            throw IllegalStateException("WearTransferProtocol CRC-32 mismatch")
        }
        return WearFrame(type = type, payload = payload)
    }

    fun encodeTelemetry(snapshot: WearTelemetrySnapshot): WearFrame =
        WearFrame(TYPE_TELEMETRY_SNAPSHOT, json.encodeToString(snapshot).toByteArray(StandardCharsets.UTF_8))

    fun decodeTelemetry(frame: WearFrame): WearTelemetrySnapshot =
        json.decodeFromString(WearTelemetrySnapshot.serializer(), String(frame.payload, StandardCharsets.UTF_8))

    fun encodeRemoteCommand(command: WearRemoteCommand, label: String? = null): WearFrame =
        WearFrame(
            TYPE_REMOTE_COMMAND,
            json.encodeToString(WearRemoteCommandPayload(command, label)).toByteArray(StandardCharsets.UTF_8)
        )

    fun decodeRemoteCommand(frame: WearFrame): WearRemoteCommandPayload =
        json.decodeFromString(WearRemoteCommandPayload.serializer(), String(frame.payload, StandardCharsets.UTF_8))

    fun encodeManifest(manifest: WearMemoManifest): WearFrame =
        WearFrame(TYPE_MEMO_MANIFEST, json.encodeToString(manifest).toByteArray(StandardCharsets.UTF_8))

    fun decodeManifest(frame: WearFrame): WearMemoManifest =
        json.decodeFromString(WearMemoManifest.serializer(), String(frame.payload, StandardCharsets.UTF_8))

    fun encodeChunk(seq: Int, data: ByteArray, offset: Int = 0, length: Int = data.size): WearFrame {
        val buf = ByteBuffer.allocate(4 + length)
        buf.putInt(seq)
        buf.put(data, offset, length)
        return WearFrame(TYPE_MEMO_CHUNK, buf.array())
    }

    fun decodeChunk(frame: WearFrame): WearMemoChunk {
        require(frame.payload.size >= 4) { "Chunk payload too short" }
        val buf = ByteBuffer.wrap(frame.payload)
        val seq = buf.int
        val data = ByteArray(frame.payload.size - 4)
        buf.get(data)
        return WearMemoChunk(seq = seq, data = data)
    }

    fun encodeCommit(transferId: String): WearFrame =
        WearFrame(TYPE_MEMO_COMMIT, transferId.toByteArray(StandardCharsets.UTF_8))

    fun decodeCommit(frame: WearFrame): String =
        String(frame.payload, StandardCharsets.UTF_8)

    fun encodeAck(ack: WearMemoAck): WearFrame =
        WearFrame(TYPE_MEMO_ACK, json.encodeToString(ack).toByteArray(StandardCharsets.UTF_8))

    fun decodeAck(frame: WearFrame): WearMemoAck =
        json.decodeFromString(WearMemoAck.serializer(), String(frame.payload, StandardCharsets.UTF_8))

    fun chunkAudioBytes(
        audioBytes: ByteArray,
        chunkSize: Int = DEFAULT_CHUNK_SIZE_BYTES
    ): List<WearFrame> {
        require(chunkSize in 64..MAX_FRAME_PAYLOAD_BYTES - 4) { "Invalid chunkSize: $chunkSize" }
        val frames = mutableListOf<WearFrame>()
        var offset = 0
        var seq = 0
        while (offset < audioBytes.size) {
            val len = minOf(chunkSize, audioBytes.size - offset)
            frames.add(encodeChunk(seq = seq++, data = audioBytes, offset = offset, length = len))
            offset += len
        }
        return frames
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(Locale.US, it) }
    }

    private fun computeFrameCrc(type: Byte, payload: ByteArray): Int {
        val crc = CRC32()
        crc.update(type.toInt() and 0xFF)
        val lenBytes = ByteBuffer.allocate(4).putInt(payload.size).array()
        crc.update(lenBytes)
        crc.update(payload)
        return crc.value.toInt()
    }
}

/**
 * Stateful pure-JVM reassembler verifying sequential chunk order, exact byte length, and SHA-256.
 */
class WearTransferReassembler {
    private var activeManifest: WearMemoManifest? = null
    private val buffer = ByteArrayOutputStream()
    private var expectedNextSeq: Int = 0

    fun begin(manifest: WearMemoManifest) {
        activeManifest = manifest
        buffer.reset()
        expectedNextSeq = 0
    }

    fun appendChunk(chunk: WearMemoChunk) {
        val manifest = requireNotNull(activeManifest) { "No active transfer manifest" }
        require(chunk.seq == expectedNextSeq) {
            "Out-of-order chunk: expected seq=$expectedNextSeq, got seq=${chunk.seq}"
        }
        buffer.write(chunk.data)
        expectedNextSeq++
        require(buffer.size().toLong() <= manifest.totalBytes) {
            "Transfer exceeded manifest totalBytes (${manifest.totalBytes})"
        }
    }

    fun commit(transferId: String): Pair<WearMemoManifest, ByteArray> {
        val manifest = requireNotNull(activeManifest) { "No active transfer manifest" }
        require(manifest.transferId == transferId) {
            "Commit transferId mismatch: expected '${manifest.transferId}', got '$transferId'"
        }
        val assembled = buffer.toByteArray()
        require(assembled.size.toLong() == manifest.totalBytes) {
            "Incomplete transfer: expected ${manifest.totalBytes} bytes, got ${assembled.size}"
        }
        val actualSha = WearTransferProtocol.sha256Hex(assembled)
        require(actualSha.equals(manifest.audioSha256, ignoreCase = false)) {
            "SHA-256 mismatch on commit: expected ${manifest.audioSha256}, got $actualSha"
        }
        reset()
        return manifest to assembled
    }

    fun reset() {
        activeManifest = null
        buffer.reset()
        expectedNextSeq = 0
    }
}
