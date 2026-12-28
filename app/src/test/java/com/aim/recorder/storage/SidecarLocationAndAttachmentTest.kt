package com.aim.recorder.storage

import com.aim.recorder.capture.CallDirection
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.codec.EncodedAudioResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SidecarLocationAndAttachmentTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun schemaV21RoundTripsLocationAndBookmarkAttachmentWhileRemainingV20Compatible() {
        val sha = SidecarStorageContract.computeSha256Hex("evidence-audio".toByteArray())
        val location = RecordingLocation(
            lat = 27.9506,
            lon = -82.4572,
            accuracyM = 12.5f,
            label = "Tampa, FL"
        )
        val meta = SidecarMetadataV2(
            schemaVersion = SidecarMetadataV2.SCHEMA_VERSION_V2_1,
            sourceType = "memo",
            direction = "memo",
            startedAtIso = "2026-12-28T15:01:19Z",
            durationMs = 45_000L,
            sha256 = sha,
            location = location
        ).withBookmark(
            offsetMs = 12_000L,
            label = "North gable leak",
            createdAtIso = "2026-12-28T15:01:31Z",
            attachment = ".props/media/memo_test_12000.jpg"
        )

        val encoded = SidecarStorageContract.encodeToJson(meta)
        assertTrue(encoded.contains("\"schema_version\": \"2.1\""))
        assertTrue(encoded.contains("\"Tampa, FL\""))
        assertTrue(encoded.contains(".props/media/memo_test_12000.jpg"))

        val decoded = SidecarStorageContract.decodeFromJson(encoded)
        assertEquals(meta, decoded)
        assertEquals(27.9506, decoded.location!!.lat, 1e-6)
        assertEquals(".props/media/memo_test_12000.jpg", decoded.bookmarks.first().attachment)

        // Legacy v2.0 JSON without location or attachment still decodes cleanly.
        val legacyV20Json = """
            {
              "schema_version": "2.0",
              "recorder": "aim-recorder",
              "recorder_version": "0.4.0",
              "source_type": "memo",
              "direction": "memo",
              "started_at_iso": "2026-12-28T15:01:19Z",
              "duration_ms": 15000,
              "codec": "aac_m4a",
              "bitrate_bps": 48000,
              "sample_rate_hz": 32000,
              "audio_source": "VOICE_RECOGNITION",
              "dsp_agc_db": 14,
              "sha256": "$sha",
              "bookmarks": [{"offset_ms": 4000, "label": "Quote"}],
              "notes": ""
            }
        """.trimIndent()
        val parsedV20 = SidecarStorageContract.decodeFromJson(legacyV20Json)
        assertEquals("2.0", parsedV20.schemaVersion)
        assertNull(parsedV20.location)
        assertNull(parsedV20.bookmarks.first().attachment)
    }

    @Test
    fun finalizesPendingPhotoEvidenceAndSupportsPostRecordingPhotoAttachment() {
        val dir = tempFolder.newFolder("AIMRecorder", "All")
        val manager = RecordingStorageManager(dir)
        val audioFile = manager.prepareAudioTarget(
            startedAtEpochMs = 1798470079000L,
            sourceType = RecordingSourceType.VOICE_MEMO,
            memoSlug = "roof_walk",
            codec = AudioCodecProfile.FLAC_LOSSLESS
        )
        assertTrue(audioFile.name.endsWith(".flac"))
        val audioBytes = "FLAC-TEST-PAYLOAD".toByteArray()
        audioFile.writeBytes(audioBytes)

        val pendingCachePhoto = File(tempFolder.root, "pending_snap.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
        }

        val finalized = manager.finalizeRecording(
            encoded = EncodedAudioResult(
                file = audioFile,
                durationMs = 12_000L,
                bytesWritten = audioBytes.size.toLong(),
                sha256 = SidecarStorageContract.computeSha256Hex(audioBytes),
                codec = AudioCodecProfile.FLAC_LOSSLESS,
                bitrateBps = 512_000,
                sampleRateHz = 32_000
            ),
            request = RecordingFinalizationRequest(
                sourceType = RecordingSourceType.VOICE_MEMO,
                direction = CallDirection.UNKNOWN,
                startedAtEpochMs = 1798470079000L,
                audioSourceUsed = "VOICE_RECOGNITION",
                dspAgcDb = 14,
                location = RecordingLocation(27.95, -82.45, 10f, "Job Site"),
                bookmarks = listOf(
                    RecordingBookmark(
                        offsetMs = 5_000L,
                        label = "Live Snap",
                        attachment = "file://${pendingCachePhoto.absolutePath}"
                    )
                )
            )
        )

        assertTrue(finalized.kept)
        val meta = finalized.metadata!!
        assertEquals("2.1", meta.schemaVersion)
        assertEquals("Job Site", meta.location?.label)
        val relPath = meta.bookmarks.first().attachment!!
        assertTrue(relPath.startsWith(".props/media/"))
        val resolvedMedia = SidecarStorageContract.resolveAttachmentFile(audioFile, relPath)
        assertNotNull(resolvedMedia)
        assertTrue(resolvedMedia!!.exists())

        // Path traversal must be rejected.
        assertNull(SidecarStorageContract.resolveAttachmentFile(audioFile, "../etc/passwd"))

        // Attach a second photo post-recording from Feed.
        val entry = manager.listRecordings().single()
        val secondJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val updated = manager.attachPhotoToBookmark(
            entry = entry,
            index = -1,
            offsetMs = 9_500L,
            jpegBytes = secondJpeg,
            labelIfNew = "Meter Reading"
        )!!
        assertEquals(2, updated.bookmarks.size)
        val secondMedia = SidecarStorageContract.resolveAttachmentFile(audioFile, updated.bookmarks[1].attachment)!!
        assertTrue(secondMedia.exists())
        assertArrayEquals(secondJpeg, secondMedia.readBytes())
    }
}
