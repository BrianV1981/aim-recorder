package com.aim.recorder.security

import com.aim.recorder.capture.CallDirection
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.codec.EncodedAudioResult
import com.aim.recorder.storage.AudioCodecProfile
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

    @Test
    fun sealsSequentialRecordingsAndDetectsTamperedAudioOrMetadata() {
        val dir = tempFolder.newFolder("AIMRecorder", "All")
        val manager = RecordingStorageManager(dir)

        fun createSealedMemo(slug: String, epochMs: Long, payload: String) {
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
        }

        createSealedMemo("first", 1798470000000L, "AUDIO-BLOCK-1")
        createSealedMemo("second", 1798470060000L, "AUDIO-BLOCK-2")
        createSealedMemo("third", 1798470120000L, "AUDIO-BLOCK-3")

        val entries = manager.listRecordings(limit = 100)
        assertEquals(3, entries.size)

        val validReport = ProvenanceChainLedger.verifyChain(entries)
        assertTrue("Clean 3-link chain must verify intact", validReport.isIntact)
        assertEquals(3, validReport.sealedCount)
        assertEquals(3, validReport.validCount)
        assertEquals(0, validReport.unsealedCount)

        // Tamper 1 byte in recording #2's audio file -> must trigger tamperedAudioFiles!
        val secondEntry = entries.first { it.audioFile.name.contains("second") }
        secondEntry.audioFile.appendBytes(byteArrayOf(0x01))

        val tamperedAudioReport = ProvenanceChainLedger.verifyChain(manager.listRecordings(limit = 100))
        assertFalse(tamperedAudioReport.isIntact)
        assertEquals(1, tamperedAudioReport.tamperedAudioFiles.size)
        assertEquals(secondEntry.audioFile.name, tamperedAudioReport.tamperedAudioFiles.first().fileName)

        // Restore audio #2, then tamper metadata durationMs in recording #3's sidecar -> brokenChainLinks!
        secondEntry.audioFile.writeBytes("AUDIO-BLOCK-2".toByteArray())
        val thirdEntry = manager.listRecordings(limit = 100).first { it.audioFile.name.contains("third") }
        val forgedMeta = thirdEntry.metadata!!.copy(durationMs = 99_999L)
        SidecarStorageContract.writeSidecarAtomically(thirdEntry.sidecarFile!!, forgedMeta)

        val tamperedMetaReport = ProvenanceChainLedger.verifyChain(manager.listRecordings(limit = 100))
        assertFalse(tamperedMetaReport.isIntact)
        assertEquals(0, tamperedMetaReport.tamperedAudioFiles.size)
        assertEquals(1, tamperedMetaReport.brokenChainLinks.size)
        assertEquals(thirdEntry.audioFile.name, tamperedMetaReport.brokenChainLinks.first().fileName)
    }
}
