package com.aim.recorder.security

import com.aim.recorder.capture.CallDirection
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.codec.EncodedAudioResult
import com.aim.recorder.storage.AudioCodecProfile
import com.aim.recorder.storage.FinalizedRecordingResult
import com.aim.recorder.storage.RecordingFinalizationRequest
import com.aim.recorder.storage.RecordingStorageManager
import com.aim.recorder.storage.SidecarStorageContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProvenanceChainLedgerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createSealedMemo(
        manager: RecordingStorageManager,
        slug: String,
        epochMs: Long,
        payload: String
    ): FinalizedRecordingResult {
        val audioFile = manager.prepareAudioTarget(
            startedAtEpochMs = epochMs,
            sourceType = RecordingSourceType.VOICE_MEMO,
            memoSlug = slug,
            codec = AudioCodecProfile.AAC_M4A
        )
        val bytes = payload.toByteArray()
        audioFile.writeBytes(bytes)
        val result = manager.finalizeRecording(
            encoded = EncodedAudioResult(
                file = audioFile,
                durationMs = 10_000L,
                bytesWritten = bytes.size.toLong(),
                sha256 = SidecarStorageContract.computeSha256Hex(bytes),
                codec = AudioCodecProfile.AAC_M4A,
                bitrateBps = 48_000,
                sampleRateHz = 32_000
            ),
            request = RecordingFinalizationRequest(
                sourceType = RecordingSourceType.VOICE_MEMO,
                direction = CallDirection.UNKNOWN,
                startedAtEpochMs = epochMs,
                audioSourceUsed = "VOICE_RECOGNITION",
                dspAgcDb = 14,
                enableProvenanceChain = true
            )
        )
        assertTrue(result.kept)
        return result
    }

    @Test
    fun sealsSequentialRecordingsAndDetectsTamperedAudioOrMetadata() {
        val dir = tempFolder.newFolder("AIMRecorder", "All")
        val manager = RecordingStorageManager(dir)

        createSealedMemo(manager, "first", 1798470000000L, "AUDIO-BLOCK-1")
        createSealedMemo(manager, "second", 1798470060000L, "AUDIO-BLOCK-2")
        createSealedMemo(manager, "third", 1798470120000L, "AUDIO-BLOCK-3")

        val validReport = ProvenanceChainLedger.verifyStorage(manager)
        assertTrue("Clean 3-link chain must verify intact", validReport.isIntact)
        assertEquals(3, validReport.sealedCount)
        assertEquals(3, validReport.validCount)
        assertEquals(0, validReport.deletedCount)
        assertEquals(0, validReport.unsealedCount)

        // Tamper 1 byte in recording #2's audio file -> must trigger tamperedAudioFiles!
        val entries = manager.listRecordings(limit = Int.MAX_VALUE)
        val secondEntry = entries.first { it.audioFile.name.contains("second") }
        secondEntry.audioFile.appendBytes(byteArrayOf(0x01))

        val tamperedAudioReport = ProvenanceChainLedger.verifyStorage(manager)
        assertFalse(tamperedAudioReport.isIntact)
        assertEquals(1, tamperedAudioReport.tamperedAudioFiles.size)
        assertEquals(secondEntry.audioFile.name, tamperedAudioReport.tamperedAudioFiles.first().fileName)

        // Restore audio #2, then tamper metadata durationMs in recording #3's sidecar -> brokenChainLinks!
        secondEntry.audioFile.writeBytes("AUDIO-BLOCK-2".toByteArray())
        val thirdEntry = manager.listRecordings(limit = Int.MAX_VALUE).first { it.audioFile.name.contains("third") }
        val forgedMeta = thirdEntry.metadata!!.copy(durationMs = 99_999L)
        SidecarStorageContract.writeSidecarAtomically(thirdEntry.sidecarFile!!, forgedMeta)

        val tamperedMetaReport = ProvenanceChainLedger.verifyStorage(manager)
        assertFalse(tamperedMetaReport.isIntact)
        assertEquals(0, tamperedMetaReport.tamperedAudioFiles.size)
        assertEquals(1, tamperedMetaReport.brokenChainLinks.size)
        assertEquals(thirdEntry.audioFile.name, tamperedMetaReport.brokenChainLinks.first().fileName)
    }

    @Test
    fun explicitUserDeletionsRecordSignedTombstonesAcrossGenesisMiddleAndTailWhileFlaggingCovertRemoval() {
        val dir = tempFolder.newFolder("AIMRecorder_Tombstones", "All")
        val manager = RecordingStorageManager(dir)

        createSealedMemo(manager, "genesis_one", 1798470000000L, "BLOCK-1")
        createSealedMemo(manager, "middle_two", 1798470060000L, "BLOCK-2")
        createSealedMemo(manager, "tail_three", 1798470120000L, "BLOCK-3")

        // 1. Explicitly delete middle recording (#2) -> chain must remain INTACT with deletedCount=1.
        val midEntry = manager.listRecordings(limit = Int.MAX_VALUE).first { it.audioFile.name.contains("middle_two") }
        assertTrue(manager.deleteRecordingExplicitly(midEntry))
        val afterMidReport = ProvenanceChainLedger.verifyStorage(manager)
        assertTrue("Explicit mid-chain delete must keep chain intact: ${afterMidReport.brokenChainLinks}", afterMidReport.isIntact)
        assertEquals(2, afterMidReport.validCount)
        assertEquals(1, afterMidReport.deletedCount)

        // 2. Explicitly delete genesis recording (#1) -> chain must remain INTACT with deletedCount=2.
        val genEntry = manager.listRecordings(limit = Int.MAX_VALUE).first { it.audioFile.name.contains("genesis_one") }
        assertTrue(manager.deleteRecordingExplicitly(genEntry))
        val afterGenReport = ProvenanceChainLedger.verifyStorage(manager)
        assertTrue("Explicit genesis (#1) delete must keep chain intact: ${afterGenReport.brokenChainLinks}", afterGenReport.isIntact)
        assertEquals(1, afterGenReport.validCount)
        assertEquals(2, afterGenReport.deletedCount)

        // 3. Explicitly delete tail (#3) AND record a brand-new recording -> new recording must advance to #4!
        val tailEntry = manager.listRecordings(limit = Int.MAX_VALUE).first { it.audioFile.name.contains("tail_three") }
        assertTrue(manager.deleteRecordingExplicitly(tailEntry))
        val fourth = createSealedMemo(manager, "fourth_after_tail_delete", 1798470180000L, "BLOCK-4")
        assertEquals(4L, fourth.metadata!!.provenance!!.chainSeq)
        createSealedMemo(manager, "fifth", 1798470240000L, "BLOCK-5")

        val afterFourthFifthReport = ProvenanceChainLedger.verifyStorage(manager)
        assertTrue("New seals after tail deletion must verify intact", afterFourthFifthReport.isIntact)
        assertEquals(2, afterFourthFifthReport.validCount)
        assertEquals(3, afterFourthFifthReport.deletedCount)

        // 4. Covertly unlink recording #4 off disk WITHOUT deleteRecordingExplicitly (no tombstone!) -> MUST FAIL!
        val fourthLive = manager.listRecordings(limit = Int.MAX_VALUE).first { it.audioFile.name.contains("fourth") }
        assertTrue(fourthLive.audioFile.delete())
        assertTrue(fourthLive.sidecarFile!!.delete())

        val covertDeleteReport = ProvenanceChainLedger.verifyStorage(manager)
        assertFalse("Covert deletion without signed tombstone must break provenance chain", covertDeleteReport.isIntact)
        assertTrue(covertDeleteReport.brokenChainLinks.isNotEmpty())
    }

    @Test
    fun verifyStorageScansBeyondDefaultListLimitWithoutDroppingGenesisLink() {
        val dir = tempFolder.newFolder("AIMRecorder_LargeChain", "All")
        val manager = RecordingStorageManager(dir)

        // Create 125 sequential recordings (> default listRecordings limit=100) so descending mtime
        // truncation would drop genesis #1..#25 if Int.MAX_VALUE were not used.
        val baseEpoch = 1798470000000L
        for (i in 1..125) {
            val res = createSealedMemo(manager, "clip_$i", baseEpoch + (i * 1_000L), "PAYLOAD-$i")
            res.audioFile!!.setLastModified(baseEpoch + (i * 1_000L))
        }

        val report = ProvenanceChainLedger.verifyStorage(manager)
        assertTrue("125-recording chain must verify 100% intact without truncation", report.isIntact)
        assertEquals(125, report.validCount)
    }
}
