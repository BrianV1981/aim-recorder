package com.aim.recorder.storage

import com.aim.recorder.capture.CallDirection
import com.aim.recorder.capture.PostRecordingReason
import com.aim.recorder.capture.RecordingRulesConfig
import com.aim.recorder.capture.RecordingRulesEngine
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.codec.EncodedAudioResult
import java.io.File
import java.util.Locale

data class ResolvedStorageLocation(
    val directory: File,
    val isCanonicalPublic: Boolean
)

data class RecordingFinalizationRequest(
    val sourceType: RecordingSourceType,
    val direction: CallDirection,
    val phoneNumber: String? = null,
    val contactName: String? = null,
    val voipApp: String? = null,
    val startedAtEpochMs: Long,
    val audioSourceUsed: String,
    val dspAgcDb: Int,
    val bookmarks: List<RecordingBookmark> = emptyList(),
    val notes: String = ""
)

data class FinalizedRecordingResult(
    val kept: Boolean,
    val reason: PostRecordingReason,
    val audioFile: File?,
    val sidecarFile: File?,
    val metadata: SidecarMetadataV2?
)

data class RecordedEntry(
    val audioFile: File,
    val sidecarFile: File?,
    val metadata: SidecarMetadataV2?,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

/**
 * Pure-JVM manager for canonical recording files and atomic .props JSON sidecars.
 */
class RecordingStorageManager(
    val storageDir: File,
    private val rulesConfigProvider: () -> RecordingRulesConfig = { RecordingRulesConfig() }
) {

    fun ensureDirectories(): Boolean {
        val propsDir = File(storageDir, SidecarStorageContract.PROPS_DIR_NAME)
        val mainOk = storageDir.exists() || storageDir.mkdirs()
        val propsOk = propsDir.exists() || propsDir.mkdirs()
        return mainOk && propsOk
    }

    fun prepareAudioTarget(
        startedAtEpochMs: Long,
        sourceType: RecordingSourceType,
        phoneNumber: String? = null,
        voipApp: String? = null,
        contactName: String? = null,
        memoSlug: String? = null,
        codec: AudioCodecProfile = AudioCodecProfile.DEFAULT
    ): File {
        ensureDirectories()
        val baseName = when (sourceType) {
            RecordingSourceType.CELLULAR -> SidecarStorageContract.buildCellularFileName(
                startedAtEpochMs = startedAtEpochMs,
                phoneNumber = phoneNumber,
                codec = codec
            )

            RecordingSourceType.VOIP -> SidecarStorageContract.buildVoipFileName(
                startedAtEpochMs = startedAtEpochMs,
                voipApp = voipApp,
                contactOrHandle = contactName ?: phoneNumber,
                codec = codec
            )

            RecordingSourceType.VOICE_MEMO -> SidecarStorageContract.buildMemoFileName(
                startedAtEpochMs = startedAtEpochMs,
                slug = memoSlug,
                codec = codec
            )
        }

        val initial = File(storageDir, baseName)
        if (!initial.exists()) return initial

        val stem = initial.nameWithoutExtension
        val ext = initial.extension
        var suffix = 2
        while (true) {
            val candidate = File(storageDir, "${stem}_$suffix.$ext")
            if (!candidate.exists()) return candidate
            suffix++
        }
    }

    fun finalizeRecording(
        encoded: EncodedAudioResult,
        request: RecordingFinalizationRequest
    ): FinalizedRecordingResult {
        val rulesEngine = RecordingRulesEngine(rulesConfigProvider())
        val decision = rulesEngine.evaluatePostRecording(
            durationMs = encoded.durationMs,
            sourceType = request.sourceType
        )

        if (!decision.shouldKeep || !encoded.file.exists() || encoded.bytesWritten <= 0L) {
            runCatching { encoded.file.delete() }
            return FinalizedRecordingResult(
                kept = false,
                reason = if (encoded.bytesWritten <= 0L) PostRecordingReason.DISCARDED_ZERO_DURATION else decision.reason,
                audioFile = null,
                sidecarFile = null,
                metadata = null
            )
        }

        val directionWire = if (request.sourceType == RecordingSourceType.VOICE_MEMO) {
            "memo"
        } else {
            request.direction.wireValue
        }

        val metadata = SidecarMetadataV2(
            sourceType = request.sourceType.wireValue,
            direction = directionWire,
            phoneNumber = request.phoneNumber,
            contactName = request.contactName,
            voipApp = request.voipApp,
            startedAtIso = SidecarStorageContract.formatUtcIsoTimestamp(request.startedAtEpochMs),
            durationMs = encoded.durationMs,
            codec = encoded.codec.id,
            bitrateBps = encoded.bitrateBps,
            sampleRateHz = encoded.sampleRateHz,
            audioSource = request.audioSourceUsed,
            dspAgcDb = request.dspAgcDb,
            sha256 = encoded.sha256,
            bookmarks = request.bookmarks.sortedBy { it.offsetMs },
            notes = request.notes,
            talkerPhone = request.phoneNumber,
            talkerIncoming = when (request.direction) {
                CallDirection.INCOMING -> true
                CallDirection.OUTGOING -> false
                CallDirection.UNKNOWN -> null
            },
            talkerTimestampMs = request.startedAtEpochMs
        )

        val sidecarFile = SidecarStorageContract.sidecarFileForAudio(encoded.file)
        SidecarStorageContract.writeSidecarAtomically(sidecarFile, metadata)

        return FinalizedRecordingResult(
            kept = true,
            reason = PostRecordingReason.KEPT,
            audioFile = encoded.file,
            sidecarFile = sidecarFile,
            metadata = metadata
        )
    }

    fun listRecordings(limit: Int = 100): List<RecordedEntry> {
        if (!storageDir.exists() || !storageDir.isDirectory) return emptyList()
        val files = storageDir.listFiles() ?: return emptyList()

        return files
            .asSequence()
            .filter { it.isFile && isSupportedAudioFile(it.name) && it.length() > 0L }
            .sortedByDescending { it.lastModified() }
            .take(limit.coerceAtLeast(1))
            .map { audioFile ->
                val sidecar = SidecarStorageContract.sidecarFileForAudio(audioFile)
                val parsed = if (sidecar.exists() && sidecar.isFile) {
                    runCatching { SidecarStorageContract.readSidecar(sidecar) }.getOrNull()
                } else {
                    null
                }
                RecordedEntry(
                    audioFile = audioFile,
                    sidecarFile = sidecar.takeIf { it.exists() },
                    metadata = parsed,
                    sizeBytes = audioFile.length(),
                    lastModifiedMs = audioFile.lastModified()
                )
            }
            .toList()
    }

    companion object {
        private val SUPPORTED_EXTENSIONS = setOf("m4a", "ogg", "amr", "wav", "aac", "mp3")

        fun isSupportedAudioFile(fileName: String): Boolean {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            return ext.isNotEmpty() && ext in SUPPORTED_EXTENSIONS
        }

        fun resolveActiveDirectory(
            externalStorageRoot: File,
            hasAllFilesAccess: Boolean,
            appExternalFilesDir: File
        ): ResolvedStorageLocation {
            if (hasAllFilesAccess) {
                val canonical = File(externalStorageRoot, SidecarStorageContract.CANONICAL_RELATIVE_DIR)
                return ResolvedStorageLocation(directory = canonical, isCanonicalPublic = true)
            }
            val fallback = File(appExternalFilesDir, "AIMRecorder/All")
            return ResolvedStorageLocation(directory = fallback, isCanonicalPublic = false)
        }
    }
}
