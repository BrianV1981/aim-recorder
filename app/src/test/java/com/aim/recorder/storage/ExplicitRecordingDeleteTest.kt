package com.aim.recorder.storage

import com.aim.recorder.capture.CallDirection
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.codec.EncodedAudioResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExplicitRecordingDeleteTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun explicitlyDeletesTargetAudioSidecarAndPhotosWithoutTouchingSiblings() {
        val dir = tempFolder.newFolder("AIMRecorder", "All")
        val manager = RecordingStorageManager(dir)

        fun saveMemo(slug: String, epochMs: Long, derivedFrom: String? = null): FinalizedRecordingResult {
            val audio = manager.prepareAudioTarget(epochMs, RecordingSourceType.VOICE_MEMO, memoSlug = slug)
            val bytes = "PAYLOAD-$slug".toByteArray()
            audio.writeBytes(bytes)
            return manager.finalizeRecording(
                encoded = EncodedAudioResult(
                    file = audio,
                    durationMs = 8_000L,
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
                    derivedFromSha256 = derivedFrom
                )
            )
        }

        val first = saveMemo("keep_me", 1798470000000L)
        val firstMeta = first.metadata!!
        val derived = saveMemo("delete_me", 1798470060000L, derivedFrom = firstMeta.sha256)
        assertEquals(firstMeta.sha256, derived.metadata!!.derivedFromSha256)

        val entriesBefore = manager.listRecordings()
        val toDelete = entriesBefore.first { it.audioFile.name.contains("delete_me") }
        val withPhoto = manager.attachPhotoToBookmark(
            entry = toDelete,
            index = -1,
            offsetMs = 2_000L,
            jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()),
            labelIfNew = "Temp Photo"
        )!!
        val photoFile = SidecarStorageContract.resolveAttachmentFile(toDelete.audioFile, withPhoto.bookmarks.first().attachment)!!
        assertTrue(photoFile.exists())

        val refreshedDeleteTarget = manager.listRecordings().first { it.audioFile.name.contains("delete_me") }
        val deleted = manager.deleteRecordingExplicitly(refreshedDeleteTarget)
        assertTrue(deleted)
        assertFalse(refreshedDeleteTarget.audioFile.exists())
        assertFalse(refreshedDeleteTarget.sidecarFile!!.exists())
        assertFalse(photoFile.exists())

        // Sibling recording remains completely untouched.
        val remaining = manager.listRecordings()
        assertEquals(1, remaining.size)
        assertTrue(remaining.single().audioFile.name.contains("keep_me"))
    }
}
