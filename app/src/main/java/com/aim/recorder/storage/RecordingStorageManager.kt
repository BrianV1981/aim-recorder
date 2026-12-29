package com.aim.recorder.storage

import com.aim.recorder.capture.CallDirection
import com.aim.recorder.capture.PostRecordingReason
import com.aim.recorder.capture.RecordingRulesConfig
import com.aim.recorder.capture.RecordingRulesEngine
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.codec.EncodedAudioResult
import com.aim.recorder.security.ProvenanceChainLedger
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
    val location: RecordingLocation? = null,
    val vaultLocked: Boolean = false,
    val enableProvenanceChain: Boolean = false,
    val derivedFromSha256: String? = null,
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

        val resolvedBookmarks = request.bookmarks
            .sortedBy { it.offsetMs }
            .map { bookmark ->
                val rawAttachment = bookmark.attachment
                if (!rawAttachment.isNullOrBlank() && rawAttachment.startsWith("file://")) {
                    val srcFile = File(rawAttachment.removePrefix("file://"))
                    if (srcFile.exists() && srcFile.isFile) {
                        val destMedia = prepareUniqueBookmarkMediaTarget(encoded.file, bookmark.offsetMs, "jpg")
                        moveOrCopyAtomically(srcFile, destMedia)
                        bookmark.copy(
                            attachment = SidecarStorageContract.relativeAttachmentPath(encoded.file, destMedia)
                        )
                    } else {
                        bookmark.copy(attachment = null)
                    }
                } else {
                    bookmark
                }
            }

        val startedIso = SidecarStorageContract.formatUtcIsoTimestamp(request.startedAtEpochMs)
        val provenanceSeal = if (request.enableProvenanceChain) {
            val existing = listRecordings(limit = Int.MAX_VALUE)
                .filter { it.audioFile.absolutePath != encoded.file.absolutePath }
            val tombstones = ProvenanceChainLedger.readTombstones(storageDir)
            ProvenanceChainLedger.nextSeal(
                existingEntries = existing,
                audioSha256 = encoded.sha256,
                startedAtIso = startedIso,
                durationMs = encoded.durationMs,
                existingTombstones = tombstones
            )
        } else {
            null
        }

        val usesV21 = request.location != null ||
            request.vaultLocked ||
            provenanceSeal != null ||
            !request.derivedFromSha256.isNullOrBlank() ||
            resolvedBookmarks.any { !it.attachment.isNullOrBlank() }
        val metadata = SidecarMetadataV2(
            schemaVersion = if (usesV21) SidecarMetadataV2.SCHEMA_VERSION_V2_1 else SidecarMetadataV2.SCHEMA_VERSION_V2,
            sourceType = request.sourceType.wireValue,
            direction = directionWire,
            phoneNumber = request.phoneNumber,
            contactName = request.contactName,
            voipApp = request.voipApp,
            startedAtIso = startedIso,
            durationMs = encoded.durationMs,
            codec = encoded.codec.id,
            bitrateBps = encoded.bitrateBps,
            sampleRateHz = encoded.sampleRateHz,
            audioSource = request.audioSourceUsed,
            dspAgcDb = request.dspAgcDb,
            sha256 = encoded.sha256,
            location = request.location,
            vaultLocked = request.vaultLocked,
            provenance = provenanceSeal,
            derivedFromSha256 = request.derivedFromSha256?.trim()?.takeIf { it.isNotEmpty() },
            bookmarks = resolvedBookmarks,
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

    /**
     * Post-hangup caller ID enrichment: when Android 12+ hides the phone number until
     * CallLog writes the entry after hangup, atomically renames an unknown cellular file
     * and updates its .props JSON sidecar with the resolved phoneNumber and contactName.
     */
    fun renameAndEnrichCallRecording(
        finalized: FinalizedRecordingResult,
        resolvedPhoneNumber: String?,
        resolvedContactName: String?,
        startedAtEpochMs: Long
    ): FinalizedRecordingResult {
        val currentAudio = finalized.audioFile ?: return finalized
        val currentMeta = finalized.metadata ?: return finalized
        if (!finalized.kept || resolvedPhoneNumber.isNullOrBlank()) return finalized

        val codec = AudioCodecProfile.fromId(currentMeta.codec)
        val newTarget = prepareAudioTarget(
            startedAtEpochMs = startedAtEpochMs,
            sourceType = RecordingSourceType.CELLULAR,
            phoneNumber = resolvedPhoneNumber,
            contactName = resolvedContactName,
            codec = codec
        )

        val finalAudio = if (currentAudio.absolutePath != newTarget.absolutePath) {
            if (currentAudio.renameTo(newTarget)) {
                newTarget
            } else {
                runCatching {
                    currentAudio.copyTo(newTarget, overwrite = true)
                    currentAudio.delete()
                    newTarget
                }.getOrDefault(currentAudio)
            }
        } else {
            currentAudio
        }

        val updatedMeta = currentMeta.copy(
            phoneNumber = resolvedPhoneNumber,
            contactName = resolvedContactName ?: currentMeta.contactName,
            talkerPhone = resolvedPhoneNumber
        )

        val oldSidecar = finalized.sidecarFile
        val newSidecar = SidecarStorageContract.sidecarFileForAudio(finalAudio)
        SidecarStorageContract.writeSidecarAtomically(newSidecar, updatedMeta)
        if (oldSidecar != null && oldSidecar.absolutePath != newSidecar.absolutePath) {
            runCatching { oldSidecar.delete() }
        }

        return finalized.copy(
            audioFile = finalAudio,
            sidecarFile = newSidecar,
            metadata = updatedMeta
        )
    }

    /**
     * Explicit user-confirmed deletion of a single recording, its .props JSON sidecar,
     * and any linked .props/media evidence photo attachments. Never invoked automatically.
     *
     * When the deleted recording carried a ProvenanceChainLedger seal, records an append-only
     * signed deletion tombstone in `.props/.chain_tombstones.json` before unlinking files so
     * integrity verification distinguishes authorized user deletions from unauthorized tampering.
     */
    fun deleteRecordingExplicitly(entry: RecordedEntry): Boolean {
        if (entry.metadata?.provenance != null) {
            runCatching { ProvenanceChainLedger.recordExplicitDeletion(storageDir, entry) }
        }
        entry.metadata?.bookmarks?.forEach { mark ->
            val mediaFile = SidecarStorageContract.resolveAttachmentFile(entry.audioFile, mark.attachment)
            if (mediaFile != null && mediaFile.exists() && mediaFile.isFile) {
                runCatching { mediaFile.delete() }
            }
        }
        val sidecar = entry.sidecarFile ?: SidecarStorageContract.sidecarFileForAudio(entry.audioFile)
        if (sidecar.exists()) {
            runCatching { sidecar.delete() }
        }
        return if (entry.audioFile.exists()) {
            runCatching { entry.audioFile.delete() }.getOrDefault(false)
        } else {
            true
        }
    }

    /**
     * Atomically toggles Private Vault protection on an existing recording's .props JSON sidecar.
     */
    fun setVaultLocked(
        entry: RecordedEntry,
        locked: Boolean
    ): SidecarMetadataV2? {
        val existing = entry.metadata ?: return null
        val updated = existing.copy(
            schemaVersion = if (locked) SidecarMetadataV2.SCHEMA_VERSION_V2_1 else existing.schemaVersion,
            vaultLocked = locked
        )
        val sidecarFile = entry.sidecarFile ?: SidecarStorageContract.sidecarFileForAudio(entry.audioFile)
        SidecarStorageContract.writeSidecarAtomically(sidecarFile, updated)
        return updated
    }

    fun updateSidecarNotesAndBookmarks(
        entry: RecordedEntry,
        newNotes: String,
        newBookmarks: List<RecordingBookmark>
    ): SidecarMetadataV2? {
        val existing = entry.metadata ?: return null
        val usesV21 = existing.location != null || newBookmarks.any { !it.attachment.isNullOrBlank() }
        val updated = existing.copy(
            schemaVersion = if (usesV21) SidecarMetadataV2.SCHEMA_VERSION_V2_1 else existing.schemaVersion,
            notes = newNotes.trim(),
            bookmarks = newBookmarks.sortedBy { it.offsetMs }
        )
        val sidecarFile = entry.sidecarFile ?: SidecarStorageContract.sidecarFileForAudio(entry.audioFile)
        SidecarStorageContract.writeSidecarAtomically(sidecarFile, updated)
        return updated
    }

    /**
     * Atomically writes [jpegBytes] into .props/media/<stem>_<offset_ms>.jpg and attaches it
     * to the bookmark at [index] (or appends a new "Photo Evidence" bookmark if [index] < 0).
     */
    fun attachPhotoToBookmark(
        entry: RecordedEntry,
        index: Int,
        offsetMs: Long,
        jpegBytes: ByteArray,
        labelIfNew: String = "Photo Evidence",
        notesOverride: String? = null
    ): SidecarMetadataV2? {
        val existing = entry.metadata ?: return null
        if (jpegBytes.isEmpty()) return existing
        val safeOffset = offsetMs.coerceAtLeast(0L)
        val targetMedia = prepareUniqueBookmarkMediaTarget(entry.audioFile, safeOffset, "jpg")
        val tmpMedia = File(targetMedia.parentFile ?: File("."), "${targetMedia.name}.tmp")
        tmpMedia.writeBytes(jpegBytes)
        moveOrCopyAtomically(tmpMedia, targetMedia)

        val relativeRef = SidecarStorageContract.relativeAttachmentPath(entry.audioFile, targetMedia)
        val updatedBookmarks = existing.bookmarks.toMutableList()
        if (index in updatedBookmarks.indices) {
            updatedBookmarks[index] = updatedBookmarks[index].copy(attachment = relativeRef)
        } else {
            updatedBookmarks.add(
                RecordingBookmark(
                    offsetMs = safeOffset,
                    label = labelIfNew.trim().ifEmpty { "Photo Evidence" },
                    createdAtIso = SidecarStorageContract.formatUtcIsoTimestamp(System.currentTimeMillis()),
                    attachment = relativeRef
                )
            )
        }
        return updateSidecarNotesAndBookmarks(
            entry = entry,
            newNotes = notesOverride ?: existing.notes,
            newBookmarks = updatedBookmarks
        )
    }

    private fun prepareUniqueBookmarkMediaTarget(audioFile: File, offsetMs: Long, extension: String): File {
        val base = SidecarStorageContract.bookmarkMediaFileForAudio(audioFile, offsetMs, extension)
        base.parentFile?.let { if (!it.exists()) it.mkdirs() }
        if (!base.exists()) return base
        val stem = base.nameWithoutExtension
        val ext = base.extension
        var suffix = 2
        while (true) {
            val candidate = File(base.parentFile, "${stem}_$suffix.$ext")
            if (!candidate.exists()) return candidate
            suffix++
        }
    }

    private fun moveOrCopyAtomically(src: File, dest: File) {
        dest.parentFile?.let { if (!it.exists()) it.mkdirs() }
        if (dest.exists()) dest.delete()
        if (!src.renameTo(dest)) {
            src.copyTo(dest, overwrite = true)
            runCatching { src.delete() }
        }
    }

    /**
     * Atomically adjusts a bookmark's label and timestamp (clamped to 0..maxDurationMs) and re-sorts.
     */
    fun updateBookmarkAt(
        entry: RecordedEntry,
        index: Int,
        newOffsetMs: Long,
        newLabel: String,
        notesOverride: String? = null
    ): SidecarMetadataV2? {
        val existing = entry.metadata ?: return null
        if (index !in existing.bookmarks.indices) return existing
        val maxMs = existing.durationMs.coerceAtLeast(0L)
        val clampedOffset = if (maxMs > 0L) newOffsetMs.coerceIn(0L, maxMs) else newOffsetMs.coerceAtLeast(0L)
        val oldMark = existing.bookmarks[index]
        val resolvedLabel = newLabel.trim().ifEmpty { oldMark.label }
        val updatedList = existing.bookmarks.toMutableList().apply {
            this[index] = oldMark.copy(offsetMs = clampedOffset, label = resolvedLabel)
        }
        return updateSidecarNotesAndBookmarks(
            entry = entry,
            newNotes = notesOverride ?: existing.notes,
            newBookmarks = updatedList
        )
    }

    /**
     * Atomically removes the bookmark at [index] from the recording's .props JSON sidecar.
     */
    fun removeBookmarkAt(
        entry: RecordedEntry,
        index: Int,
        notesOverride: String? = null
    ): SidecarMetadataV2? {
        val existing = entry.metadata ?: return null
        if (index !in existing.bookmarks.indices) return existing
        val updatedList = existing.bookmarks.filterIndexed { i, _ -> i != index }
        return updateSidecarNotesAndBookmarks(
            entry = entry,
            newNotes = notesOverride ?: existing.notes,
            newBookmarks = updatedList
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
        private val SUPPORTED_EXTENSIONS = setOf("m4a", "ogg", "flac", "amr", "wav", "aac", "mp3")

        fun isSupportedAudioFile(fileName: String): Boolean {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            return ext.isNotEmpty() && ext in SUPPORTED_EXTENSIONS
        }

        fun filterAndSearch(
            entries: List<RecordedEntry>,
            query: String,
            sourceFilter: RecordingSourceType? = null
        ): List<RecordedEntry> {
            val q = query.trim().lowercase(Locale.US)
            return entries.filter { entry ->
                val meta = entry.metadata
                val matchesSource = if (sourceFilter == null) {
                    true
                } else {
                    meta?.sourceType.equals(sourceFilter.wireValue, ignoreCase = true) ||
                        (meta == null && entry.audioFile.name.startsWith(
                            when (sourceFilter) {
                                RecordingSourceType.CELLULAR -> "phone_"
                                RecordingSourceType.VOIP -> "voip_"
                                RecordingSourceType.VOICE_MEMO -> "memo_"
                            },
                            ignoreCase = true
                        ))
                }
                if (!matchesSource) return@filter false
                if (q.isEmpty()) return@filter true

                entry.audioFile.name.lowercase(Locale.US).contains(q) ||
                    (meta?.contactName?.lowercase(Locale.US)?.contains(q) == true) ||
                    (meta?.phoneNumber?.lowercase(Locale.US)?.contains(q) == true) ||
                    (meta?.voipApp?.lowercase(Locale.US)?.contains(q) == true) ||
                    (meta?.notes?.lowercase(Locale.US)?.contains(q) == true) ||
                    (meta?.bookmarks?.any { it.label.lowercase(Locale.US).contains(q) } == true)
            }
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
