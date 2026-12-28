package com.aim.recorder.security

import com.aim.recorder.storage.ProvenanceSeal
import com.aim.recorder.storage.RecordedEntry
import com.aim.recorder.storage.SidecarStorageContract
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
    val brokenChainLinks: List<ChainIntegrityIssue>
) {
    val isIntact: Boolean
        get() = tamperedAudioFiles.isEmpty() && brokenChainLinks.isEmpty()
}

/**
 * Pure-JVM cryptographic provenance hash-chain ledger for tamper-evident audio recordings.
 *
 * Chains each recording's SHA-256 audio digest with the preceding recording's chain hash,
 * monotonic sequence number, UTC ISO timestamp, and duration:
 *   chain_hash = SHA-256("chain_seq|prev_sha256|audio_sha256|started_at_iso|duration_ms")
 *
 * Modifying a single byte of any historical recording or altering its metadata breaks the
 * cryptographic seal and is deterministically flagged by [verifyChain].
 */
object ProvenanceChainLedger {

    val GENESIS_PREV_SHA256: String = "0".repeat(64)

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

    fun nextSeal(
        existingEntries: List<RecordedEntry>,
        audioSha256: String,
        startedAtIso: String,
        durationMs: Long
    ): ProvenanceSeal {
        val latestSealed = existingEntries
            .mapNotNull { it.metadata?.provenance }
            .maxByOrNull { it.chainSeq }

        val nextSeq = (latestSealed?.chainSeq ?: 0L) + 1L
        val prevHash = latestSealed?.chainHash ?: GENESIS_PREV_SHA256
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

    fun verifyChain(
        entries: List<RecordedEntry>,
        verifyAudioFileBytes: Boolean = true
    ): ChainVerificationReport {
        val sealedEntries = entries
            .filter { it.metadata?.provenance != null }
            .sortedBy { it.metadata!!.provenance!!.chainSeq }
        val unsealedCount = entries.size - sealedEntries.size

        val tamperedAudio = mutableListOf<ChainIntegrityIssue>()
        val brokenLinks = mutableListOf<ChainIntegrityIssue>()
        var validCount = 0

        var expectedPrevHash = GENESIS_PREV_SHA256
        var previousSeq = 0L

        for (entry in sealedEntries) {
            val meta = entry.metadata!!
            val seal = meta.provenance!!
            var entryValid = true

            // 1. Verify audio bytes on disk still match recorded SHA-256.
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

            // 2. Verify link to predecessor seal (first sealed entry must link to genesis if seq==1).
            val prevExpected = if (previousSeq == 0L && seal.chainSeq == 1L) {
                GENESIS_PREV_SHA256
            } else {
                expectedPrevHash
            }
            if (previousSeq > 0L && seal.chainSeq != previousSeq + 1L) {
                brokenLinks.add(
                    ChainIntegrityIssue(
                        fileName = entry.audioFile.name,
                        chainSeq = seal.chainSeq,
                        reason = "Sequence gap: expected #${previousSeq + 1L}, found #${seal.chainSeq}"
                    )
                )
                entryValid = false
            }
            if (!seal.prevSha256.equals(prevExpected, ignoreCase = false)) {
                brokenLinks.add(
                    ChainIntegrityIssue(
                        fileName = entry.audioFile.name,
                        chainSeq = seal.chainSeq,
                        reason = "Previous chain hash mismatch (chain broken or predecessor altered)"
                    )
                )
                entryValid = false
            }

            // 3. Recompute canonical chain hash from sidecar metadata.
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

        return ChainVerificationReport(
            totalRecordings = entries.size,
            sealedCount = sealedEntries.size,
            validCount = validCount,
            unsealedCount = unsealedCount,
            tamperedAudioFiles = tamperedAudio,
            brokenChainLinks = brokenLinks
        )
    }
}
