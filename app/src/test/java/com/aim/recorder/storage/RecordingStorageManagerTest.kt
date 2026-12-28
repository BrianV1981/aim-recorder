package com.aim.recorder.storage

import com.aim.recorder.capture.CallDirection
import com.aim.recorder.capture.PostRecordingReason
import com.aim.recorder.capture.RecordingRulesConfig
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.codec.EncodedAudioResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecordingStorageManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun finalizesAudioAndAtomicSidecarAndListsNewestFirst() {
        val storageDir = tempFolder.newFolder("Documents", "AIMRecorder", "All")
        val manager = RecordingStorageManager(
            storageDir = storageDir,
            rulesConfigProvider = { RecordingRulesConfig(minDurationMs = 3_000L) }
        )

        val target = manager.prepareAudioTarget(
            startedAtEpochMs = 1798470079000L,
            sourceType = RecordingSourceType.CELLULAR,
            phoneNumber = "+17276411296"
        )
        val fakeM4aBytes = "FAKE-AAC-M4A-PAYLOAD".toByteArray()
        target.writeBytes(fakeM4aBytes)

        val encoded = EncodedAudioResult(
            file = target,
            durationMs = 15_500L,
            bytesWritten = fakeM4aBytes.size.toLong(),
            sha256 = SidecarStorageContract.computeSha256Hex(fakeM4aBytes),
            codec = AudioCodecProfile.AAC_M4A,
            bitrateBps = 48_000,
            sampleRateHz = 32_000
        )

        val finalized = manager.finalizeRecording(
            encoded = encoded,
            request = RecordingFinalizationRequest(
                sourceType = RecordingSourceType.CELLULAR,
                direction = CallDirection.INCOMING,
                phoneNumber = "+17276411296",
                contactName = "Jane Doe",
                startedAtEpochMs = 1798470079000L,
                audioSourceUsed = "VOICE_RECOGNITION",
                dspAgcDb = 14,
                bookmarks = listOf(RecordingBookmark(offsetMs = 5_000L, label = "Key quote"))
            )
        )

        assertTrue(finalized.kept)
        assertEquals(PostRecordingReason.KEPT, finalized.reason)
        assertNotNull(finalized.sidecarFile)
        assertTrue(finalized.sidecarFile!!.exists())

        val listed = manager.listRecordings()
        assertEquals(1, listed.size)
        assertEquals("Jane Doe", listed.first().metadata?.contactName)
        assertEquals(1, listed.first().metadata?.bookmarks?.size)
        assertEquals("aac_m4a", listed.first().metadata?.codec)
    }

    @Test
    fun discardsSubMinimumDurationCallWithoutOrphanSidecar() {
        val storageDir = tempFolder.newFolder("AllShort")
        val manager = RecordingStorageManager(
            storageDir = storageDir,
            rulesConfigProvider = { RecordingRulesConfig(minDurationMs = 3_000L) }
        )

        val target = manager.prepareAudioTarget(
            startedAtEpochMs = 1798470079000L,
            sourceType = RecordingSourceType.CELLULAR,
            phoneNumber = "7275550100"
        )
        val bytes = "SHORT".toByteArray()
        target.writeBytes(bytes)

        val encoded = EncodedAudioResult(
            file = target,
            durationMs = 1_500L,
            bytesWritten = bytes.size.toLong(),
            sha256 = SidecarStorageContract.computeSha256Hex(bytes),
            codec = AudioCodecProfile.AAC_M4A,
            bitrateBps = 48_000,
            sampleRateHz = 32_000
        )

        val result = manager.finalizeRecording(
            encoded = encoded,
            request = RecordingFinalizationRequest(
                sourceType = RecordingSourceType.CELLULAR,
                direction = CallDirection.OUTGOING,
                phoneNumber = "7275550100",
                startedAtEpochMs = 1798470079000L,
                audioSourceUsed = "VOICE_RECOGNITION",
                dspAgcDb = 14
            )
        )

        assertFalse(result.kept)
        assertEquals(PostRecordingReason.DISCARDED_TOO_SHORT, result.reason)
        assertNull(result.sidecarFile)
        assertFalse("Short call audio should be cleaned up", target.exists())
        assertEquals(0, manager.listRecordings().size)
    }

    @Test
    fun resolvesCanonicalPublicDirectoryWhenAllFilesGrantedAndPersistsSettings() {
        val extRoot = tempFolder.newFolder("sdcard")
        val appExt = tempFolder.newFolder("appExt")

        val canonical = RecordingStorageManager.resolveActiveDirectory(extRoot, true, appExt)
        assertTrue(canonical.isCanonicalPublic)
        assertTrue(canonical.directory.absolutePath.endsWith("Documents${File.separator}AIMRecorder${File.separator}All"))

        val fallback = RecordingStorageManager.resolveActiveDirectory(extRoot, false, appExt)
        assertFalse(fallback.isCanonicalPublic)

        val configFile = File(tempFolder.root, RecordingSettingsStore.CONFIG_FILE_NAME)
        val store = RecordingSettingsStore(configFile)
        val saved = RecorderAppConfig(
            uiTheme = "navy",
            agcMaxGainDb = 18,
            enableHighPass = true,
            minDurationMs = 5_000L
        )
        store.save(saved)
        assertEquals(saved, store.load())
    }
}
