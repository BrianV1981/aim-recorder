package com.aim.recorder.codec

import android.content.Context
import com.aim.recorder.capture.CallDirection
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.dsp.AudioClipEditor
import com.aim.recorder.security.StandaloneSyncCoordinator
import com.aim.recorder.security.VaultFilterPolicy
import com.aim.recorder.storage.AimBackupHandshake
import com.aim.recorder.storage.AudioCodecProfile
import com.aim.recorder.storage.RecordedEntry
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.storage.RecordingBookmark
import com.aim.recorder.storage.RecordingFinalizationRequest
import com.aim.recorder.storage.RecordingStorageManager
import java.io.File

data class StudioEditResult(
    val success: Boolean,
    val outputFile: File? = null,
    val durationMs: Long = 0L,
    val bookmarkCount: Int = 0,
    val message: String
)

/**
 * Non-destructive Copy-on-Edit audio processing runner.
 *
 * Always writes a new derived recording (*_trim / *_cut / *_splice) with remapped bookmarks,
 * derived_from_sha256 lineage, and fresh provenance seal — leaving original sealed recordings
 * completely untouched.
 */
object StudioEditEngine {

    fun trimRecording(
        context: Context,
        storageManager: RecordingStorageManager,
        entry: RecordedEntry,
        startMs: Long,
        endMs: Long,
        config: RecorderAppConfig
    ): StudioEditResult {
        return runCatching {
            val targetCodec = config.resolvedCodec()
            val decoded = AudioClipDecoder.decodeToMonoPcm16(entry.audioFile, targetCodec.defaultSampleRateHz)
            val edited = AudioClipEditor.trim(decoded.samples, decoded.sampleRateHz, startMs, endMs)
            if (edited.isEmpty()) {
                return StudioEditResult(false, message = "Selected trim range is empty.")
            }
            val remappedMarks = AudioClipEditor.remapBookmarksAfterTrim(
                bookmarks = entry.metadata?.bookmarks.orEmpty(),
                startMs = startMs,
                endMs = endMs
            )
            val slug = "${entry.audioFile.nameWithoutExtension.take(28)}_trim"
            encodeAndFinalizeDerived(
                context = context,
                storageManager = storageManager,
                samples = edited,
                sampleRateHz = decoded.sampleRateHz,
                slug = slug,
                bookmarks = remappedMarks,
                derivedFromSha256 = entry.metadata?.sha256,
                notes = buildDerivedNote("Trimmed", entry.audioFile.name, entry.metadata?.notes),
                config = config
            )
        }.getOrElse { err ->
            StudioEditResult(false, message = "Trim failed: ${err.message ?: err.javaClass.simpleName}")
        }
    }

    fun cutRecordingRange(
        context: Context,
        storageManager: RecordingStorageManager,
        entry: RecordedEntry,
        cutStartMs: Long,
        cutEndMs: Long,
        config: RecorderAppConfig
    ): StudioEditResult {
        return runCatching {
            val targetCodec = config.resolvedCodec()
            val decoded = AudioClipDecoder.decodeToMonoPcm16(entry.audioFile, targetCodec.defaultSampleRateHz)
            val edited = AudioClipEditor.cutRange(decoded.samples, decoded.sampleRateHz, cutStartMs, cutEndMs)
            if (edited.isEmpty()) {
                return StudioEditResult(false, message = "Cut removed all audio; adjust range.")
            }
            val remappedMarks = AudioClipEditor.remapBookmarksAfterCut(
                bookmarks = entry.metadata?.bookmarks.orEmpty(),
                cutStartMs = cutStartMs,
                cutEndMs = cutEndMs
            )
            val slug = "${entry.audioFile.nameWithoutExtension.take(28)}_cut"
            encodeAndFinalizeDerived(
                context = context,
                storageManager = storageManager,
                samples = edited,
                sampleRateHz = decoded.sampleRateHz,
                slug = slug,
                bookmarks = remappedMarks,
                derivedFromSha256 = entry.metadata?.sha256,
                notes = buildDerivedNote("Cut middle section from", entry.audioFile.name, entry.metadata?.notes),
                config = config
            )
        }.getOrElse { err ->
            StudioEditResult(false, message = "Cut failed: ${err.message ?: err.javaClass.simpleName}")
        }
    }

    fun spliceRecordings(
        context: Context,
        storageManager: RecordingStorageManager,
        entries: List<RecordedEntry>,
        outputTitle: String?,
        config: RecorderAppConfig
    ): StudioEditResult {
        if (entries.size < 2) {
            return StudioEditResult(false, message = "Select at least 2 recordings to splice together.")
        }
        return runCatching {
            val targetCodec = config.resolvedCodec()
            val targetRate = targetCodec.defaultSampleRateHz
            val decodedClips = entries.map { AudioClipDecoder.decodeToMonoPcm16(it.audioFile, targetRate) }
            val spliced = AudioClipEditor.spliceClips(
                clips = decodedClips.map { it.samples },
                sampleRateHz = targetRate
            )
            if (spliced.isEmpty()) {
                return StudioEditResult(false, message = "Selected clips contained no decodable audio.")
            }
            val remappedMarks = AudioClipEditor.remapBookmarksAfterSplice(
                clipDurationsMs = decodedClips.map { it.durationMs },
                clipBookmarks = entries.map { it.metadata?.bookmarks.orEmpty() }
            )
            val slug = outputTitle?.trim()?.takeIf { it.isNotEmpty() } ?: "spliced_${entries.size}_clips"
            val sourceNames = entries.joinToString(" + ") { it.audioFile.name }
            encodeAndFinalizeDerived(
                context = context,
                storageManager = storageManager,
                samples = spliced,
                sampleRateHz = targetRate,
                slug = slug,
                bookmarks = remappedMarks,
                derivedFromSha256 = entries.first().metadata?.sha256,
                notes = "Spliced from: $sourceNames",
                config = config
            )
        }.getOrElse { err ->
            StudioEditResult(false, message = "Splice failed: ${err.message ?: err.javaClass.simpleName}")
        }
    }

    private fun encodeAndFinalizeDerived(
        context: Context,
        storageManager: RecordingStorageManager,
        samples: ShortArray,
        sampleRateHz: Int,
        slug: String,
        bookmarks: List<RecordingBookmark>,
        derivedFromSha256: String?,
        notes: String,
        config: RecorderAppConfig
    ): StudioEditResult {
        val encoder = AudioEncoderFactory.create(
            requested = config.resolvedCodec(),
            sampleRateHz = sampleRateHz
        )
        val codecProfile: AudioCodecProfile = encoder.codecProfile
        val nowMs = System.currentTimeMillis()
        val targetFile = storageManager.prepareAudioTarget(
            startedAtEpochMs = nowMs,
            sourceType = RecordingSourceType.VOICE_MEMO,
            memoSlug = slug,
            codec = codecProfile
        )

        var started = false
        val encoded = try {
            encoder.start(targetFile)
            started = true
            val chunkSize = (sampleRateHz / 25).coerceAtLeast(640) // 40 ms chunks
            val scratch = ShortArray(chunkSize)
            var offset = 0
            while (offset < samples.size) {
                val len = minOf(chunkSize, samples.size - offset)
                System.arraycopy(samples, offset, scratch, 0, len)
                encoder.encodePcm16(scratch, len)
                offset += len
            }
            val result = encoder.finish()
            started = false
            result
        } catch (t: Throwable) {
            if (started) runCatching { encoder.abort() }
            throw t
        }

        val finalized = storageManager.finalizeRecording(
            encoded = encoded,
            request = RecordingFinalizationRequest(
                sourceType = RecordingSourceType.VOICE_MEMO,
                direction = CallDirection.UNKNOWN,
                startedAtEpochMs = nowMs,
                audioSourceUsed = "STUDIO_CLIP_EDITOR",
                dspAgcDb = 0,
                enableProvenanceChain = config.provenanceChainEnabled,
                derivedFromSha256 = derivedFromSha256,
                bookmarks = bookmarks,
                notes = notes
            )
        )

        if (!finalized.kept || finalized.audioFile == null || finalized.metadata == null) {
            return StudioEditResult(false, message = "Edited clip discarded (${finalized.reason}).")
        }

        if (VaultFilterPolicy.shouldAllowExternalSync(finalized.metadata, config.syncVaultRecordings)) {
            AimBackupHandshake.notifyRecordingFinalized(
                context = context.applicationContext,
                audioFile = finalized.audioFile,
                sidecarFile = finalized.sidecarFile,
                metadata = finalized.metadata
            )
            StandaloneSyncCoordinator.dispatchAsync(
                config = config,
                audioFile = finalized.audioFile,
                sidecarFile = finalized.sidecarFile,
                metadata = finalized.metadata
            )
        }

        val sealTag = finalized.metadata.provenance?.let { " · Seal #${it.chainSeq}" }.orEmpty()
        return StudioEditResult(
            success = true,
            outputFile = finalized.audioFile,
            durationMs = finalized.metadata.durationMs,
            bookmarkCount = finalized.metadata.bookmarks.size,
            message = "Saved ${finalized.audioFile.name} (${finalized.metadata.durationMs / 1000L}s, ${finalized.metadata.bookmarks.size} marks$sealTag)"
        )
    }

    private fun buildDerivedNote(verb: String, sourceFileName: String, originalNotes: String?): String {
        val prefix = "$verb $sourceFileName (copy-on-edit; original preserved)."
        return if (originalNotes.isNullOrBlank()) prefix else "$prefix\n$originalNotes"
    }
}
