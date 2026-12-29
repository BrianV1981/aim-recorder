package com.aim.recorder.security

import com.aim.recorder.storage.ProvenanceSeal
import com.aim.recorder.storage.RecordedEntry
import com.aim.recorder.storage.RecordingStorageManager
import com.aim.recorder.storage.SidecarStorageContract
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.charset.StandardCharsets

data class ChainIntegrityIssue(
    val fileName: String,
    val chainSeq: Long,
    val reason: String
)

data class ChainVerificationReport(
    val totalRecordings: Int,
    val sealedCount: Int,
    val validCount: Int,
    val unsealedCount: Int,
    val tamperedAudioFiles: List<ChainIntegrityIssue>,
    val brokenChainLinks: List<ChainIntegrityIssue>,
    val deletedCount: Int = 0
) {
    val isIntact: Boolean
        get() = tamperedAudioFiles.isEmpty() && brokenChainLinks.isEmpty()
}

/**
 * Signed tombstone entry persisted in `.props/.chain_tombstones.json` when the user explicitly
 * confirms manual deletion of a provenance-sealed recording via [RecordingStorageManager.deleteRecordingExplicitly].
 *
 * Preserves the exact cryptographic link (`chain_seq`, `prev_sha256`, `chain_hash`) plus a dedicated
 * `tombstone_hash` so [ProvenanceChainLedger.verifyChain] distinguishes authorized user deletions from
 * covert file removal or altered chain metadata.
 */
@Serializable
data class ProvenanceDeletionTombstone(
    @SerialName("chain_seq") val chainSeq: Long,
    @SerialName("deleted_file_name") val deletedFileName: String,
    @SerialName("deleted_audio_sha256") val deletedAudioSha256: String,
    @SerialName("started_at_iso") val startedAtIso: String,
    @SerialName("duration_ms") val durationMs: Long,
    @SerialName("prev_sha256") val prevSha256: String,
    @SerialName("chain_hash") val chainHash: String,
    @SerialName("deleted_at_iso") val deletedAtIso: String,
    @SerialName("tombstone_hash") val tombstoneHash: String
)

/**
 * Pure-JVM cryptographic provenance hash-chain ledger for tamper-evident audio recordings.
 *
 * Chains each recording's SHA-256 audio digest with the preceding recording's chain hash,
 * monotonic sequence number, UTC ISO timestamp, and duration:
 *   chain_hash = SHA-256("chain_seq|prev_sha256|audio_sha256|started_at_iso|duration_ms")
 *
 * Modifying a single byte of any historical recording, altering its metadata, or silently removing
 * a recording off disk without a signed tombstone breaks the cryptographic seal and is
 * deterministically flagged by [verifyChain].
 */
object ProvenanceChainLedger {

    const val TOMBSTONES_FILE_NAME = ".chain_tombstones.json"
    val GENESIS_PREV_SHA256: String = "0".repeat(64)

    fun tombstonesFile(storageDir: File): File {
        return File(File(storageDir, SidecarStorageContract.PROPS_DIR_NAME), TOMBSTONES_FILE_NAME)
    }

    fun computeChainHash(
        chainSeq: Long,
        prevSha256: String,
        audioSha256: String,
        startedAtIso: String,
        durationMs: Long
    ): String {
        val canonicalPayload = "$chainSeq|$prevSha256|$audioSha256|$startedAtIso|$durationMs"
        return SidecarStorageContract.computeSha256Hex(canonicalPayload.toByteArray(StandardCharsets.UTF_8))
    }

    fun computeTombstoneHash(
        chainSeq: Long,
        prevSha256: String,
        deletedAudioSha256: String,
        chainHash: String,
        deletedAtIso: String
    ): String {
        val payload = "TOMBSTONE|$chainSeq|$prevSha256|$deletedAudioSha256|$chainHash|$deletedAtIso"
        return SidecarStorageContract.computeSha256Hex(payload.toByteArray(StandardCharsets.UTF_8))
    }

    fun readTombstones(storageDir: File): List<ProvenanceDeletionTombstone> {
        val file = tombstonesFile(storageDir)
        if (!file.exists() || !file.isFile) return emptyList()
        return runCatching {
            SidecarStorageContract.json.decodeFromString<List<ProvenanceDeletionTombstone>>(
                file.readText(StandardCharsets.UTF_8)
            ).sortedBy { it.chainSeq }
        }.getOrDefault(emptyList())
    }

    fun recordExplicitDeletion(
        storageDir: File,
        entry: RecordedEntry,
        deletedAtEpochMs: Long = System.currentTimeMillis()
    ): ProvenanceDeletionTombstone? {
        val meta = entry.metadata ?: return null
        val seal = meta.provenance ?: return null
        val deletedAtIso = SidecarStorageContract.formatUtcIsoTimestamp(deletedAtEpochMs)
        val tHash = computeTombstoneHash(
            chainSeq = seal.chainSeq,
            prevSha256 = seal.prevSha256,
            deletedAudioSha256 = meta.sha256,
            chainHash = seal.chainHash,
            deletedAtIso = deletedAtIso
        )
        val tombstone = ProvenanceDeletionTombstone(
            chainSeq = seal.chainSeq,
            deletedFileName = entry.audioFile.name,
            deletedAudioSha256 = meta.sha256,
            startedAtIso = meta.startedAtIso,
            durationMs = meta.durationMs,
            prevSha256 = seal.prevSha256,
            chainHash = seal.chainHash,
            deletedAtIso = deletedAtIso,
            tombstoneHash = tHash
        )

        val existing = readTombstones(storageDir).filterNot { it.chainSeq == seal.chainSeq }
        val updated = (existing + tombstone).sortedBy { it.chainSeq }
        writeTombstonesAtomically(storageDir, updated)
        return tombstone
    }

    private fun writeTombstonesAtomically(
        storageDir: File,
        tombstones: List<ProvenanceDeletionTombstone>
    ) {
        val target = tombstonesFile(storageDir)
        val parent = target.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val payload = SidecarStorageContract.json.encodeToString(tombstones)
        val tmp = File(parent ?: File("."), "${target.name}.tmp")
        tmp.writeText(payload, StandardCharsets.UTF_8)
        if (target.exists() && !tmp.renameTo(target)) {
            if (!target.delete() || !tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } else if (!target.exists() && !tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    fun nextSeal(
        existingEntries: List<RecordedEntry>,
        audioSha256: String,
        startedAtIso: String,
        durationMs: Long,
        existingTombstones: List<ProvenanceDeletionTombstone> = emptyList()
    ): ProvenanceSeal {
        val latestLive = existingEntries
            .mapNotNull { it.metadata?.provenance }
            .maxByOrNull { it.chainSeq }
        val latestTombstone = existingTombstones.maxByOrNull { it.chainSeq }

        val (lastSeq, prevHash) = when {
            latestLive != null && latestTombstone != null -> {
                if (latestLive.chainSeq >= latestTombstone.chainSeq) {
                    latestLive.chainSeq to latestLive.chainHash
                } else {
                    latestTombstone.chainSeq to latestTombstone.chainHash
                }
            }
            latestLive != null -> latestLive.chainSeq to latestLive.chainHash
            latestTombstone != null -> latestTombstone.chainSeq to latestTombstone.chainHash
            else -> 0L to GENESIS_PREV_SHA256
        }

        val nextSeq = lastSeq + 1L
        val hash = computeChainHash(
            chainSeq = nextSeq,
            prevSha256 = prevHash,
            audioSha256 = audioSha256,
            startedAtIso = startedAtIso,
            durationMs = durationMs
        )
        return ProvenanceSeal(
            chainSeq = nextSeq,
            prevSha256 = prevHash,
            chainHash = hash
        )
    }

    fun verifyStorage(
        storageManager: RecordingStorageManager,
        verifyAudioFileBytes: Boolean = true
    ): ChainVerificationReport {
        val allEntries = storageManager.listRecordings(limit = Int.MAX_VALUE)
        val tombstones = readTombstones(storageManager.storageDir)
        return verifyChain(
            entries = allEntries,
            verifyAudioFileBytes = verifyAudioFileBytes,
            tombstones = tombstones
        )
    }

    private sealed interface ChainTimelineNode {
        val chainSeq: Long

        data class Live(val entry: RecordedEntry) : ChainTimelineNode {
            override val chainSeq: Long = entry.metadata!!.provenance!!.chainSeq
        }

        data class Tombstoned(val tombstone: ProvenanceDeletionTombstone) : ChainTimelineNode {
            override val chainSeq: Long = tombstone.chainSeq
        }
    }

    fun verifyChain(
        entries: List<RecordedEntry>,
        verifyAudioFileBytes: Boolean = true,
        tombstones: List<ProvenanceDeletionTombstone> = emptyList()
    ): ChainVerificationReport {
        val sealedEntries = entries
            .filter { it.metadata?.provenance != null }
            .sortedBy { it.metadata!!.provenance!!.chainSeq }
        val unsealedCount = entries.size - sealedEntries.size

        val tamperedAudio = mutableListOf<ChainIntegrityIssue>()
        val brokenLinks = mutableListOf<ChainIntegrityIssue>()
        var validCount = 0
        var deletedValidCount = 0

        val liveSeqs = sealedEntries.mapTo(HashSet()) { it.metadata!!.provenance!!.chainSeq }
        for (t in tombstones) {
            if (t.chainSeq in liveSeqs) {
                brokenLinks.add(
                    ChainIntegrityIssue(
                        fileName = t.deletedFileName,
                        chainSeq = t.chainSeq,
                        reason = "Duplicate sequence #${t.chainSeq}: live file and deletion tombstone both exist"
                    )
                )
            }
        }

        val timeline: List<ChainTimelineNode> = buildList {
            sealedEntries.forEach { add(ChainTimelineNode.Live(it)) }
            tombstones.filterNot { it.chainSeq in liveSeqs }.forEach { add(ChainTimelineNode.Tombstoned(it)) }
        }.sortedBy { it.chainSeq }

        var expectedPrevHash = GENESIS_PREV_SHA256
        var previousSeq = 0L

        for (node in timeline) {
            when (node) {
                is ChainTimelineNode.Live -> {
                    val entry = node.entry
                    val meta = entry.metadata!!
                    val seal = meta.provenance!!
                    var entryValid = true

                    if (verifyAudioFileBytes) {
                        if (!entry.audioFile.exists()) {
                            tamperedAudio.add(
                                ChainIntegrityIssue(
                                    fileName = entry.audioFile.name,
                                    chainSeq = seal.chainSeq,
                                    reason = "Audio file missing on disk"
                                )
                            )
                            entryValid = false
                        } else {
                            val actualSha = SidecarStorageContract.computeSha256Hex(entry.audioFile)
                            if (!actualSha.equals(meta.sha256, ignoreCase = false)) {
                                tamperedAudio.add(
                                    ChainIntegrityIssue(
                                        fileName = entry.audioFile.name,
                                        chainSeq = seal.chainSeq,
                                        reason = "Audio SHA-256 mismatch (file bytes altered)"
                                    )
                                )
                                entryValid = false
                            }
                        }
                    }

                    if (seal.chainSeq != previousSeq + 1L) {
                        brokenLinks.add(
                            ChainIntegrityIssue(
                                fileName = entry.audioFile.name,
                                chainSeq = seal.chainSeq,
                                reason = "Sequence gap: expected #${previousSeq + 1L}, found #${seal.chainSeq}"
                            )
                        )
                        entryValid = false
                    }
                    if (!seal.prevSha256.equals(expectedPrevHash, ignoreCase = false)) {
                        brokenLinks.add(
                            ChainIntegrityIssue(
                                fileName = entry.audioFile.name,
                                chainSeq = seal.chainSeq,
                                reason = "Previous chain hash mismatch (chain broken or predecessor altered)"
                            )
                        )
                        entryValid = false
                    }

                    val recomputed = computeChainHash(
                        chainSeq = seal.chainSeq,
                        prevSha256 = seal.prevSha256,
                        audioSha256 = meta.sha256,
                        startedAtIso = meta.startedAtIso,
                        durationMs = meta.durationMs
                    )
                    if (!recomputed.equals(seal.chainHash, ignoreCase = false)) {
                        brokenLinks.add(
                            ChainIntegrityIssue(
                                fileName = entry.audioFile.name,
                                chainSeq = seal.chainSeq,
                                reason = "Chain seal hash mismatch (metadata altered)"
                            )
                        )
                        entryValid = false
                    }

                    if (entryValid) validCount++
                    expectedPrevHash = seal.chainHash
                    previousSeq = seal.chainSeq
                }

                is ChainTimelineNode.Tombstoned -> {
                    val t = node.tombstone
                    var tombstoneValid = true

                    if (t.chainSeq != previousSeq + 1L) {
                        brokenLinks.add(
                            ChainIntegrityIssue(
                                fileName = t.deletedFileName,
                                chainSeq = t.chainSeq,
                                reason = "Sequence gap before tombstone: expected #${previousSeq + 1L}, found #${t.chainSeq}"
                            )
                        )
                        tombstoneValid = false
                    }
                    if (!t.prevSha256.equals(expectedPrevHash, ignoreCase = false)) {
                        brokenLinks.add(
                            ChainIntegrityIssue(
                                fileName = t.deletedFileName,
                                chainSeq = t.chainSeq,
                                reason = "Tombstone previous chain hash mismatch"
                            )
                        )
                        tombstoneValid = false
                    }

                    val recomputedChain = computeChainHash(
                        chainSeq = t.chainSeq,
                        prevSha256 = t.prevSha256,
                        audioSha256 = t.deletedAudioSha256,
                        startedAtIso = t.startedAtIso,
                        durationMs = t.durationMs
                    )
                    if (!recomputedChain.equals(t.chainHash, ignoreCase = false)) {
                        brokenLinks.add(
                            ChainIntegrityIssue(
                                fileName = t.deletedFileName,
                                chainSeq = t.chainSeq,
                                reason = "Tombstone original chain seal mismatch"
                            )
                        )
                        tombstoneValid = false
                    }

                    val recomputedTombstone = computeTombstoneHash(
                        chainSeq = t.chainSeq,
                        prevSha256 = t.prevSha256,
                        deletedAudioSha256 = t.deletedAudioSha256,
                        chainHash = t.chainHash,
                        deletedAtIso = t.deletedAtIso
                    )
                    if (!recomputedTombstone.equals(t.tombstoneHash, ignoreCase = false)) {
                        brokenLinks.add(
                            ChainIntegrityIssue(
                                fileName = t.deletedFileName,
                                chainSeq = t.chainSeq,
                                reason = "Tombstone signature hash mismatch"
                            )
                        )
                        tombstoneValid = false
                    }

                    if (tombstoneValid) deletedValidCount++
                    expectedPrevHash = t.chainHash
                    previousSeq = t.chainSeq
                }
            }
        }

        return ChainVerificationReport(
            totalRecordings = entries.size,
            sealedCount = sealedEntries.size,
            validCount = validCount,
            unsealedCount = unsealedCount,
            tamperedAudioFiles = tamperedAudio,
            brokenChainLinks = brokenLinks,
            deletedCount = deletedValidCount
        )
    }
}
