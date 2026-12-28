package com.aim.recorder.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SidecarMetadataModelsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun lockedDefaultCodecIsAacM4aAt48Kbps32Khz() {
        val codec = AudioCodecProfile.DEFAULT
        assertEquals(AudioCodecProfile.AAC_M4A, codec)
        assertEquals("aac_m4a", codec.id)
        assertEquals("m4a", codec.extension)
        assertEquals(48_000, codec.defaultBitrateBps)
        assertEquals(32_000, codec.defaultSampleRateHz)
        assertEquals("Documents/AIMRecorder/All", SidecarStorageContract.CANONICAL_RELATIVE_DIR)
    }

    @Test
    fun buildsTalkerCompatibleSanitizedFilenamesAndSidecarPaths() {
        // 2026-12-28T15:01:19Z in epoch ms
        val epochMs = 1798470079000L

        val cellular = SidecarStorageContract.buildCellularFileName(epochMs, "+1 (727) 641-1296")
        assertEquals("phone_20261228-150119_+1_727_641-1296.m4a", cellular)

        val voip = SidecarStorageContract.buildVoipFileName(
            epochMs,
            voipApp = "WhatsApp",
            contactOrHandle = "../../Jane Doe",
            codec = AudioCodecProfile.OPUS_OGG
        )
        assertEquals("voip_whatsapp_20261228-150119_Jane_Doe.ogg", voip)
        assertFalse("Path traversal must be stripped", voip.contains(".."))

        val memo = SidecarStorageContract.buildMemoFileName(epochMs, "Roof Estimate - Main St")
        assertEquals("memo_20261228-150119_roof_estimate_-_main_st.m4a", memo)

        val rootDir = tempFolder.newFolder("Documents", "AIMRecorder", "All")
        val audioFile = File(rootDir, cellular)
        val sidecarFile = SidecarStorageContract.sidecarFileForAudio(audioFile)
        assertEquals(".props", sidecarFile.parentFile?.name)
        assertEquals("phone_20261228-150119_+1_727_641-1296.json", sidecarFile.name)
    }

    @Test
    fun roundTripsSchemaV2WithBookmarksAndAtomicWrite() {
        val sampleAudioBytes = "AIM-RECORDER-TEST-AUDIO-FRAME".toByteArray()
        val sha256 = SidecarStorageContract.computeSha256Hex(sampleAudioBytes)
        assertEquals(64, sha256.length)

        val base = SidecarMetadataV2(
            sourceType = "cellular",
            direction = "incoming",
            phoneNumber = "+17276411296",
            contactName = "Jane Doe",
            startedAtIso = "2026-12-28T15:01:19Z",
            durationMs = 992_000L,
            sha256 = sha256,
            notes = "Roof inspection follow-up",
            talkerTimestampMs = 1798470079000L
        )
            .withBookmark(offsetMs = 252_000L, label = "Quote price & address")
            .withBookmark(offsetMs = 45_000L, label = "Confirm callback window")

        // Bookmarks must remain sorted by offset_ms.
        assertEquals(45_000L, base.bookmarks[0].offsetMs)
        assertEquals(252_000L, base.bookmarks[1].offsetMs)
        assertEquals(true, base.talkerIncoming)
        assertEquals("+17276411296", base.talkerPhone)

        val audioDir = tempFolder.newFolder("All")
        val audioFile = File(audioDir, "phone_20261228-150119_+17276411296.m4a")
        audioFile.writeBytes(sampleAudioBytes)
        assertEquals(sha256, SidecarStorageContract.computeSha256Hex(audioFile))

        val sidecarFile = SidecarStorageContract.sidecarFileForAudio(audioFile)
        SidecarStorageContract.writeSidecarAtomically(sidecarFile, base)

        assertTrue(sidecarFile.exists())
        assertFalse("Temp file must not remain after atomic write", File(sidecarFile.parentFile, "${sidecarFile.name}.tmp").exists())

        val reloaded = SidecarStorageContract.readSidecar(sidecarFile)
        assertEquals(base, reloaded)
        assertEquals("2.0", reloaded.schemaVersion)
        assertEquals("aac_m4a", reloaded.codec)
        assertEquals(48_000, reloaded.bitrateBps)
    }

    @Test
    fun decodesLegacyTalkerAcrSidecarJsonGracefully() {
        val legacyJson = """
            {
              "phone": "+17276411296",
              "name": "Jane Doe",
              "incoming": true,
              "timestamp": 1798470079000,
              "duration": 125000
            }
        """.trimIndent()

        val parsed = SidecarStorageContract.decodeFromJson(legacyJson)
        assertEquals("1.0-talker-compat", parsed.schemaVersion)
        assertEquals("incoming", parsed.direction)
        assertEquals("+17276411296", parsed.phoneNumber)
        assertEquals("Jane Doe", parsed.contactName)
        assertEquals(125_000L, parsed.durationMs)
        assertEquals("2026-12-28T15:01:19Z", parsed.startedAtIso)
        assertEquals("amr", parsed.codec)
    }
}
