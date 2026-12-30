package com.aim.recorder.wear

import com.aim.recorder.wear.protocol.WearBookmarkDto
import com.aim.recorder.wear.protocol.WearMemoManifest
import com.aim.recorder.wear.protocol.WearTransferProtocol
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

data class WearQueueSyncSummary(
    val attempted: Int,
    val synced: Int,
    val remaining: Int,
    val prunedInvalidCount: Int = 0
)

/**
 * Pure-JVM offline transfer queue for wrist voice memos captured on Wear OS.
 *
 * Persists finalized .m4a audio + atomic .manifest.json pairs in FIFO order, drains them
 * over any framed RFCOMM stream, prunes orphaned/corrupt manifest stubs, and preserves
 * unacknowledged audio files on disk across transient Bluetooth disconnects.
 */
object WearPendingMemoQueue {

    const val MANIFEST_SUFFIX = ".manifest.json"
    const val AUDIO_SUFFIX = ".m4a"

    fun audioFileForTransfer(pendingDir: File, transferId: String): File =
        File(pendingDir, "$transferId$AUDIO_SUFFIX")

    fun manifestFileForTransfer(pendingDir: File, transferId: String): File =
        File(pendingDir, "$transferId$MANIFEST_SUFFIX")

    fun enqueueMemo(
        pendingDir: File,
        transferId: String,
        watchDeviceName: String,
        startedAtEpochMs: Long,
        durationMs: Long,
        audioFile: File,
        bookmarks: List<WearBookmarkDto>,
        sampleRateHz: Int = 32_000,
        bitrateBps: Int = 48_000,
        codecId: String = "aac_m4a"
    ): WearMemoManifest {
        require(transferId.isNotBlank()) { "transferId must not be blank" }
        require(audioFile.exists() && audioFile.length() > 0L) {
            "Cannot enqueue missing or empty wrist memo: ${audioFile.absolutePath}"
        }
        if (!pendingDir.exists()) {
            pendingDir.mkdirs()
        }

        val bytes = audioFile.readBytes()
        val normalizedBookmarks = bookmarks
            .map { mark ->
                mark.copy(
                    offsetMs = mark.offsetMs.coerceAtLeast(0L),
                    label = mark.label.trim().ifEmpty { "Wrist Mark" }
                )
            }
            .sortedBy { it.offsetMs }

        val manifest = WearMemoManifest(
            transferId = transferId,
            watchDeviceName = watchDeviceName.trim().ifEmpty { "Wear OS Watch" },
            startedAtEpochMs = startedAtEpochMs,
            durationMs = durationMs.coerceAtLeast(1_000L),
            sampleRateHz = sampleRateHz,
            bitrateBps = bitrateBps,
            codecId = codecId,
            audioSha256 = WearTransferProtocol.sha256Hex(bytes),
            totalBytes = bytes.size.toLong(),
            bookmarks = normalizedBookmarks
        )

        val targetManifest = manifestFileForTransfer(pendingDir, transferId)
        val tempManifest = File(pendingDir, "$transferId$MANIFEST_SUFFIX.tmp")
        tempManifest.writeText(
            WearTransferProtocol.json.encodeToString(manifest),
            StandardCharsets.UTF_8
        )
        if (targetManifest.exists()) {
            targetManifest.delete()
        }
        if (!tempManifest.renameTo(targetManifest)) {
            tempManifest.copyTo(targetManifest, overwrite = true)
            runCatching { tempManifest.delete() }
        }
        return manifest
    }

    fun listPendingManifestFiles(pendingDir: File): List<File> {
        val files = pendingDir.listFiles() ?: return emptyList()
        return files
            .filter { it.isFile && it.name.endsWith(MANIFEST_SUFFIX) }
            .sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
    }

    fun countPendingMemos(pendingDir: File): Int {
        val files = pendingDir.listFiles() ?: return 0
        return files.count { file ->
            if (!file.isFile || !file.name.endsWith(MANIFEST_SUFFIX)) {
                false
            } else {
                val transferId = file.name.removeSuffix(MANIFEST_SUFFIX)
                val audio = audioFileForTransfer(pendingDir, transferId)
                audio.isFile && audio.length() > 0L
            }
        }
    }

    fun drainQueueOverStream(
        pendingDir: File,
        input: InputStream,
        output: OutputStream,
        chunkSize: Int = WearTransferProtocol.DEFAULT_CHUNK_SIZE_BYTES
    ): WearQueueSyncSummary {
        val manifests = listPendingManifestFiles(pendingDir)
        var attempted = 0
        var synced = 0
        var pruned = 0

        for (manifestFile in manifests) {
            val manifest = runCatching {
                WearTransferProtocol.json.decodeFromString(
                    WearMemoManifest.serializer(),
                    manifestFile.readText(StandardCharsets.UTF_8)
                )
            }.getOrNull()

            if (manifest == null) {
                runCatching { manifestFile.delete() }
                pruned++
                continue
            }

            val audioFile = audioFileForTransfer(pendingDir, manifest.transferId)
            if (!audioFile.isFile || audioFile.length() <= 0L) {
                runCatching { manifestFile.delete() }
                pruned++
                continue
            }

            attempted++
            val outcome = runCatching {
                val audioBytes = audioFile.readBytes()
                WearTransferProtocol.writeFrame(output, WearTransferProtocol.encodeManifest(manifest))
                WearTransferProtocol.chunkAudioBytes(audioBytes, chunkSize = chunkSize).forEach { chunk ->
                    WearTransferProtocol.writeFrame(output, chunk)
                }
                WearTransferProtocol.writeFrame(output, WearTransferProtocol.encodeCommit(manifest.transferId))

                val ackFrame = WearTransferProtocol.readFrame(input) ?: return@runCatching null
                if (ackFrame.type != WearTransferProtocol.TYPE_MEMO_ACK) {
                    return@runCatching null
                }
                WearTransferProtocol.decodeAck(ackFrame)
            }.getOrNull()

            if (outcome == null) {
                // Stream closed or interrupted mid-transfer; preserve audio + manifest for next retry.
                break
            }

            if (outcome.accepted && outcome.transferId == manifest.transferId) {
                runCatching { manifestFile.delete() }
                runCatching { audioFile.delete() }
                synced++
            }
        }

        return WearQueueSyncSummary(
            attempted = attempted,
            synced = synced,
            remaining = countPendingMemos(pendingDir),
            prunedInvalidCount = pruned
        )
    }

    fun formatPostSyncBanner(summary: WearQueueSyncSummary): String {
        return when {
            summary.remaining == 0 && summary.synced > 0 ->
                "Synced ${summary.synced} memo(s) to phone"
            summary.remaining == 0 ->
                "All wrist memos synced"
            summary.synced > 0 ->
                "Synced ${summary.synced} · ${summary.remaining} queued"
            else ->
                "Queued offline (${summary.remaining})"
        }
    }
}
