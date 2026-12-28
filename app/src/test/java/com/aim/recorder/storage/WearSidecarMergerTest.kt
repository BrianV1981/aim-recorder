package com.aim.recorder.storage

import com.aim.recorder.wear.protocol.WearBookmarkDto
import com.aim.recorder.wear.protocol.WearMemoManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WearSidecarMergerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun mergesWristMemoWithBookmarksSealsProvenanceAndDeduplicatesRetries() {
        val dir = tempFolder.newFolder("AIMRecorder", "All")
        val storage = RecordingStorageManager(dir)
        val audioBytes = "WEAR-OS-GALAXY-WATCH-M4A-AUDIO".toByteArray()
        val sha = SidecarStorageContract.computeSha256Hex(audioBytes)

        val manifest = WearMemoManifest(
            transferId = "tx-watch-42",
            watchDeviceName = "Galaxy Watch 6",
            startedAtEpochMs = 1798470079000L,
            durationMs = 14_200L,
            audioSha256 = sha,
            totalBytes = audioBytes.size.toLong(),
            bookmarks = listOf(
                WearBookmarkDto(offsetMs = 8_000L, label = "Price Quote"),
                WearBookmarkDto(offsetMs = 2_500L, label = "Address")
            )
        )

        val first = WearSidecarMerger.mergeIncomingWatchMemo(
            storageManager = storage,
            manifest = manifest,
            audioBytes = audioBytes,
            enableProvenanceChain = true
        )
        assertTrue(first.accepted)
        assertFalse(first.duplicate)
        assertNotNull(first.audioFile)
        assertNotNull(first.sidecarFile)
        assertTrue(first.audioFile!!.name.contains("watch_galaxy_watch_6"))
        val mergedMeta = first.metadata!!
        assertEquals(2, mergedMeta.bookmarks.size)
        assertEquals("Address", mergedMeta.bookmarks[0].label)
        assertEquals(1L, mergedMeta.provenance?.chainSeq)

        // Retrying the identical transfer must deduplicate cleanly without writing a second file.
        val retry = WearSidecarMerger.mergeIncomingWatchMemo(
            storageManager = storage,
            manifest = manifest,
            audioBytes = audioBytes,
            enableProvenanceChain = true
        )
        assertTrue(retry.accepted)
        assertTrue(retry.duplicate)
        assertEquals(1, storage.listRecordings().size)

        // Corrupted payload must be rejected before touching storage.
        val bad = WearSidecarMerger.mergeIncomingWatchMemo(
            storageManager = storage,
            manifest = manifest,
            audioBytes = "CORRUPTED-BYTES".toByteArray(),
            enableProvenanceChain = true
        )
        assertFalse(bad.accepted)
        assertEquals("sha256_mismatch", bad.reason)
    }
}
