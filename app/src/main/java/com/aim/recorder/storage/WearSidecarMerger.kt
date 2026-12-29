package com.aim.recorder.storage

import com.aim.recorder.capture.CallDirection
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.codec.EncodedAudioResult
import com.aim.recorder.wear.protocol.WearMemoManifest
import java.io.File

data class WearMergeResult(
    val accepted: Boolean,
    val duplicate: Boolean,
    val audioFile: File? = null,
    val sidecarFile: File? = null,
    val metadata: SidecarMetadataV2? = null,
    val reason: String
)

/**
 * Pure-JVM phone-side ingest, deduplication, and Schema v2.1 sidecar merger for
 * offline wrist memos transferred from the Wear OS companion (:wear).
 */
object WearSidecarMerger {

    fun mergeIncomingWatchMemo(
        storageManager: RecordingStorageManager,
        manifest: WearMemoManifest,
        audioBytes: ByteArray,
        enableProvenanceChain: Boolean = true
    ): WearMergeResult {
        if (audioBytes.isEmpty()) {
            return WearMergeResult(accepted = false, duplicate = false, reason = "empty_payload")
        }

        val actualSha = SidecarStorageContract.computeSha256Hex(audioBytes)
        if (!actualSha.equals(manifest.audioSha256, ignoreCase = false)) {
            return WearMergeResult(accepted = false, duplicate = false, reason = "sha256_mismatch")
        }

        // Strict SHA-256 deduplication so retried watch transfers never duplicate files on phone.
        val existingEntries = storageManager.listRecordings(limit = Int.MAX_VALUE)
        val duplicateEntry = existingEntries.firstOrNull { entry ->
            entry.metadata?.sha256.equals(actualSha, ignoreCase = true)
        }
        if (duplicateEntry != null) {
            return WearMergeResult(
                accepted = true,
                duplicate = true,
                audioFile = duplicateEntry.audioFile,
                sidecarFile = duplicateEntry.sidecarFile,
                metadata = duplicateEntry.metadata,
                reason = "duplicate_already_synced"
            )
        }

        val codec = AudioCodecProfile.fromId(manifest.codecId)
        val deviceToken = SidecarStorageContract.sanitizeFileToken(manifest.watchDeviceName, fallback = "wear")
        val targetFile = storageManager.prepareAudioTarget(
            startedAtEpochMs = manifest.startedAtEpochMs,
            sourceType = RecordingSourceType.VOICE_MEMO,
            memoSlug = "watch_$deviceToken",
            codec = codec
        )

        val tmpFile = File(targetFile.parentFile ?: File("."), "${targetFile.name}.tmp")
        tmpFile.writeBytes(audioBytes)
        if (targetFile.exists()) targetFile.delete()
        if (!tmpFile.renameTo(targetFile)) {
            tmpFile.copyTo(targetFile, overwrite = true)
            runCatching { tmpFile.delete() }
        }

        val mergedBookmarks = manifest.bookmarks
            .map { dto ->
                RecordingBookmark(
                    offsetMs = dto.offsetMs.coerceAtLeast(0L),
                    label = dto.label.trim().ifEmpty { "Watch Mark" },
                    createdAtIso = dto.createdAtIso
                )
            }
            .sortedBy { it.offsetMs }

        val finalized = storageManager.finalizeRecording(
            encoded = EncodedAudioResult(
                file = targetFile,
                durationMs = manifest.durationMs.coerceAtLeast(1_000L),
                bytesWritten = targetFile.length(),
                sha256 = actualSha,
                codec = codec,
                bitrateBps = manifest.bitrateBps.coerceAtLeast(8_000),
                sampleRateHz = manifest.sampleRateHz.coerceAtLeast(8_000)
            ),
            request = RecordingFinalizationRequest(
                sourceType = RecordingSourceType.VOICE_MEMO,
                direction = CallDirection.UNKNOWN,
                startedAtEpochMs = manifest.startedAtEpochMs,
                audioSourceUsed = "WEAR_OS_${deviceToken.uppercase()}",
                dspAgcDb = 0,
                enableProvenanceChain = enableProvenanceChain,
                bookmarks = mergedBookmarks,
                notes = "Synced from ${manifest.watchDeviceName}"
            )
        )

        return if (finalized.kept && finalized.audioFile != null && finalized.metadata != null) {
            WearMergeResult(
                accepted = true,
                duplicate = false,
                audioFile = finalized.audioFile,
                sidecarFile = finalized.sidecarFile,
                metadata = finalized.metadata,
                reason = "merged"
            )
        } else {
            WearMergeResult(
                accepted = false,
                duplicate = false,
                reason = "finalization_rejected:${finalized.reason}"
            )
        }
    }
}
