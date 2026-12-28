package com.aim.recorder.storage

import com.aim.recorder.capture.CallDirection
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.codec.EncodedAudioResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SidecarMutationAndSearchTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun postHangupEnrichmentRenamesUnknownAudioAndUpdatesSidecarAtomically() {
        val storageDir = tempFolder.newFolder("All")
        val manager = RecordingStorageManager(storageDir)
        val startedMs = 1798476965000L

        val unknownTarget = manager.prepareAudioTarget(
            startedAtEpochMs = startedMs,
            sourceType = RecordingSourceType.CELLULAR,
            phoneNumber = null
        )
        assertTrue(unknownTarget.name.contains("_unknown.m4a"))
        val bytes = "CELLULAR-AAC-DATA".toByteArray()
        unknownTarget.writeBytes(bytes)

        val finalized = manager.finalizeRecording(
            encoded = EncodedAudioResult(
                file = unknownTarget,
                durationMs = 12_000L,
                bytesWritten = bytes.size.toLong(),
                sha256 = SidecarStorageContract.computeSha256Hex(bytes),
                codec = AudioCodecProfile.AAC_M4A,
                bitrateBps = 48_000,
                sampleRateHz = 32_000
            ),
            request = RecordingFinalizationRequest(
                sourceType = RecordingSourceType.CELLULAR,
                direction = CallDirection.INCOMING,
                phoneNumber = null,
                startedAtEpochMs = startedMs,
                audioSourceUsed = "VOICE_RECOGNITION",
                dspAgcDb = 14
            )
        )
        val oldSidecar = finalized.sidecarFile!!
        assertTrue(oldSidecar.exists())

        val enriched = manager.renameAndEnrichCallRecording(
            finalized = finalized,
            resolvedPhoneNumber = "+17276411296",
            resolvedContactName = "Jane Doe",
            startedAtEpochMs = startedMs
        )

        assertTrue(enriched.audioFile!!.name.contains("+17276411296.m4a"))
        assertTrue(enriched.audioFile.exists())
        assertFalse("Old unknown audio file should be moved", unknownTarget.exists())
        assertFalse("Old unknown sidecar should be removed", oldSidecar.exists())
        assertTrue(enriched.sidecarFile!!.exists())
        assertEquals("+17276411296", enriched.metadata?.phoneNumber)
        assertEquals("Jane Doe", enriched.metadata?.contactName)
        assertEquals("+17276411296", enriched.metadata?.talkerPhone)
    }

    @Test
    fun updatesInlineNotesBookmarksAndSupportsSearchAndSourceFiltering() {
        val storageDir = tempFolder.newFolder("SearchAll")
        val manager = RecordingStorageManager(storageDir)

        val memoFile = manager.prepareAudioTarget(
            startedAtEpochMs = 1798476965000L,
            sourceType = RecordingSourceType.VOICE_MEMO,
            memoSlug = "roof_estimate"
        )
        val memoBytes = "MEMO-AUDIO".toByteArray()
        memoFile.writeBytes(memoBytes)
        manager.finalizeRecording(
            encoded = EncodedAudioResult(
                file = memoFile,
                durationMs = 8_000L,
                bytesWritten = memoBytes.size.toLong(),
                sha256 = SidecarStorageContract.computeSha256Hex(memoBytes),
                codec = AudioCodecProfile.AAC_M4A,
                bitrateBps = 48_000,
                sampleRateHz = 32_000
            ),
            request = RecordingFinalizationRequest(
                sourceType = RecordingSourceType.VOICE_MEMO,
                direction = CallDirection.UNKNOWN,
                startedAtEpochMs = 1798476965000L,
                audioSourceUsed = "VOICE_RECOGNITION",
                dspAgcDb = 14
            )
        )

        val callFile = manager.prepareAudioTarget(
            startedAtEpochMs = 1798477065000L,
            sourceType = RecordingSourceType.CELLULAR,
            phoneNumber = "+18135550199"
        )
        val callBytes = "CALL-AUDIO".toByteArray()
        callFile.writeBytes(callBytes)
        manager.finalizeRecording(
            encoded = EncodedAudioResult(
                file = callFile,
                durationMs = 20_000L,
                bytesWritten = callBytes.size.toLong(),
                sha256 = SidecarStorageContract.computeSha256Hex(callBytes),
                codec = AudioCodecProfile.AAC_M4A,
                bitrateBps = 48_000,
                sampleRateHz = 32_000
            ),
            request = RecordingFinalizationRequest(
                sourceType = RecordingSourceType.CELLULAR,
                direction = CallDirection.OUTGOING,
                phoneNumber = "+18135550199",
                contactName = "Bob Builder",
                startedAtEpochMs = 1798477065000L,
                audioSourceUsed = "VOICE_RECOGNITION",
                dspAgcDb = 14
            )
        )

        val entries = manager.listRecordings()
        val memoEntry = entries.first { it.audioFile.name.startsWith("memo_") }

        val updated = manager.updateSidecarNotesAndBookmarks(
            entry = memoEntry,
            newNotes = "Replace 400 sq ft shingle section",
            newBookmarks = listOf(
                RecordingBookmark(offsetMs = 5_000L, label = "Material quote"),
                RecordingBookmark(offsetMs = 1_500L, label = "Street address")
            )
        )
        assertNotNull(updated)
        assertEquals("Street address", updated!!.bookmarks.first().label)
        assertEquals("Replace 400 sq ft shingle section", updated.notes)

        val refreshed = manager.listRecordings()
        assertEquals(1, RecordingStorageManager.filterAndSearch(refreshed, "shingle").size)
        assertEquals(1, RecordingStorageManager.filterAndSearch(refreshed, "Material quote").size)
        assertEquals(1, RecordingStorageManager.filterAndSearch(refreshed, "", RecordingSourceType.CELLULAR).size)
        assertEquals(1, RecordingStorageManager.filterAndSearch(refreshed, "Bob", RecordingSourceType.CELLULAR).size)
        assertEquals(0, RecordingStorageManager.filterAndSearch(refreshed, "Bob", RecordingSourceType.VOICE_MEMO).size)
    }
}
