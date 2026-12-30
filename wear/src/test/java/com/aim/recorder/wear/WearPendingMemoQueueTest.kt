package com.aim.recorder.wear

import com.aim.recorder.wear.protocol.WearBookmarkDto
import com.aim.recorder.wear.protocol.WearMemoAck
import com.aim.recorder.wear.protocol.WearMemoManifest
import com.aim.recorder.wear.protocol.WearTransferProtocol
import com.aim.recorder.wear.protocol.WearTransferReassembler
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.charset.StandardCharsets
import java.util.Collections

class WearPendingMemoQueueTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun enqueuesOfflineMemosAtomicallySortsBookmarksAndDrainsFifoOverFramedStream() {
        val pendingDir = tempFolder.newFolder("pending_memos")

        val audioBytes1 = ByteArray(1_050) { idx -> ((idx * 17 + 3) and 0xFF).toByte() }
        val audioFile1 = WearPendingMemoQueue.audioFileForTransfer(pendingDir, "wear_1001").apply {
            writeBytes(audioBytes1)
        }
        val manifest1 = WearPendingMemoQueue.enqueueMemo(
            pendingDir = pendingDir,
            transferId = "wear_1001",
            watchDeviceName = "Galaxy Watch 7",
            startedAtEpochMs = 1798600001000L,
            durationMs = 8_400L,
            audioFile = audioFile1,
            bookmarks = listOf(
                WearBookmarkDto(offsetMs = 6_200L, label = "Second Mark", createdAtIso = "2026-12-30T08:00:06Z"),
                WearBookmarkDto(offsetMs = 1_400L, label = "  First Mark ", createdAtIso = "2026-12-30T08:00:01Z")
            )
        )
        WearPendingMemoQueue.manifestFileForTransfer(pendingDir, "wear_1001").setLastModified(1_000_000L)

        val audioBytes2 = "SECOND-OFFLINE-WRIST-MEMO-AAC-M4A".toByteArray(StandardCharsets.UTF_8)
        val audioFile2 = WearPendingMemoQueue.audioFileForTransfer(pendingDir, "wear_1002").apply {
            writeBytes(audioBytes2)
        }
        WearPendingMemoQueue.enqueueMemo(
            pendingDir = pendingDir,
            transferId = "wear_1002",
            watchDeviceName = "Galaxy Watch 7",
            startedAtEpochMs = 1798600020000L,
            durationMs = 4_100L,
            audioFile = audioFile2,
            bookmarks = emptyList()
        )
        WearPendingMemoQueue.manifestFileForTransfer(pendingDir, "wear_1002").setLastModified(2_000_000L)

        assertEquals(2, WearPendingMemoQueue.countPendingMemos(pendingDir))
        assertEquals(listOf("First Mark", "Second Mark"), manifest1.bookmarks.map { it.label })
        assertFalse(File(pendingDir, "wear_1001.manifest.json.tmp").exists())

        val received = Collections.synchronizedList(mutableListOf<Pair<WearMemoManifest, ByteArray>>())
        val watchToPhoneOut = PipedOutputStream()
        val phoneFromWatchIn = PipedInputStream(watchToPhoneOut, 65_536)
        val phoneToWatchOut = PipedOutputStream()
        val watchFromPhoneIn = PipedInputStream(phoneToWatchOut, 65_536)

        val phoneServer = Thread({
            val reassembler = WearTransferReassembler()
            try {
                while (true) {
                    val frame = WearTransferProtocol.readFrame(phoneFromWatchIn) ?: break
                    when (frame.type) {
                        WearTransferProtocol.TYPE_MEMO_MANIFEST ->
                            reassembler.begin(WearTransferProtocol.decodeManifest(frame))
                        WearTransferProtocol.TYPE_MEMO_CHUNK ->
                            reassembler.appendChunk(WearTransferProtocol.decodeChunk(frame))
                        WearTransferProtocol.TYPE_MEMO_COMMIT -> {
                            val txId = WearTransferProtocol.decodeCommit(frame)
                            val committed = reassembler.commit(txId)
                            received.add(committed)
                            WearTransferProtocol.writeFrame(
                                phoneToWatchOut,
                                WearTransferProtocol.encodeAck(WearMemoAck(transferId = txId, accepted = true))
                            )
                        }
                    }
                }
            } finally {
                runCatching { phoneToWatchOut.close() }
                runCatching { phoneFromWatchIn.close() }
            }
        }, "test-phone-rfcomm-server")
        phoneServer.start()

        val summary = try {
            WearPendingMemoQueue.drainQueueOverStream(
                pendingDir = pendingDir,
                input = watchFromPhoneIn,
                output = watchToPhoneOut,
                chunkSize = 128
            )
        } finally {
            runCatching { watchToPhoneOut.close() }
            runCatching { watchFromPhoneIn.close() }
            phoneServer.join(5_000L)
        }

        assertEquals(2, summary.attempted)
        assertEquals(2, summary.synced)
        assertEquals(0, summary.remaining)
        assertEquals("Synced 2 memo(s) to phone", WearPendingMemoQueue.formatPostSyncBanner(summary))
        assertEquals(0, WearPendingMemoQueue.countPendingMemos(pendingDir))
        assertFalse(audioFile1.exists())
        assertFalse(audioFile2.exists())

        assertEquals(2, received.size)
        assertEquals("wear_1001", received[0].first.transferId)
        assertArrayEquals(audioBytes1, received[0].second)
        assertEquals(2, received[0].first.bookmarks.size)
        assertEquals(1_400L, received[0].first.bookmarks[0].offsetMs)
        assertEquals("wear_1002", received[1].first.transferId)
        assertArrayEquals(audioBytes2, received[1].second)
    }

    @Test
    fun preservesUnacknowledgedMemosOnDisconnectOrRejectAndPrunesOrphanedManifests() {
        val pendingDir = tempFolder.newFolder("pending_offline_retry")

        // 1. Create an orphaned manifest (missing .m4a) and a corrupt manifest file
        File(pendingDir, "wear_orphan.manifest.json").writeText(
            """{"transfer_id":"wear_orphan","started_at_epoch_ms":1000,"duration_ms":1000,"audio_sha256":"00","total_bytes":4}""",
            StandardCharsets.UTF_8
        ).also { File(pendingDir, "wear_orphan.manifest.json").setLastModified(100_000L) }
        File(pendingDir, "wear_corrupt.manifest.json").writeText(
            "{not-valid-json",
            StandardCharsets.UTF_8
        ).also { File(pendingDir, "wear_corrupt.manifest.json").setLastModified(200_000L) }

        // 2. Enqueue a real wrist memo behind them
        val audioBytes = "SURVIVES-BLUETOOTH-DROP-M4A".toByteArray(StandardCharsets.UTF_8)
        val audioFile = WearPendingMemoQueue.audioFileForTransfer(pendingDir, "wear_keep").apply {
            writeBytes(audioBytes)
        }
        WearPendingMemoQueue.enqueueMemo(
            pendingDir = pendingDir,
            transferId = "wear_keep",
            watchDeviceName = "Pixel Watch 3",
            startedAtEpochMs = 1798601000000L,
            durationMs = 6_000L,
            audioFile = audioFile,
            bookmarks = listOf(WearBookmarkDto(offsetMs = 2_000L, label = "Keep Safe"))
        )
        WearPendingMemoQueue.manifestFileForTransfer(pendingDir, "wear_keep").setLastModified(300_000L)

        // countPendingMemos ignores orphaned manifests lacking .m4a files
        assertEquals(1, WearPendingMemoQueue.countPendingMemos(pendingDir))

        // First attempt: phone server drops connection before sending ACK
        run {
            val watchOut = PipedOutputStream()
            val phoneIn = PipedInputStream(watchOut, 65_536)
            val phoneOut = PipedOutputStream()
            val watchIn = PipedInputStream(phoneOut, 65_536)

            val droppingServer = Thread({
                // Read manifest then abruptly close streams (simulating Bluetooth link loss)
                runCatching { WearTransferProtocol.readFrame(phoneIn) }
                runCatching { phoneOut.close() }
                runCatching { phoneIn.close() }
            }, "test-dropping-server")
            droppingServer.start()

            val dropSummary = try {
                WearPendingMemoQueue.drainQueueOverStream(pendingDir, watchIn, watchOut, chunkSize = 64)
            } finally {
                runCatching { watchOut.close() }
                runCatching { watchIn.close() }
                droppingServer.join(5_000L)
            }

            assertEquals(2, dropSummary.prunedInvalidCount)
            assertFalse(File(pendingDir, "wear_orphan.manifest.json").exists())
            assertFalse(File(pendingDir, "wear_corrupt.manifest.json").exists())
            assertEquals(1, dropSummary.attempted)
            assertEquals(0, dropSummary.synced)
            assertEquals(1, dropSummary.remaining)
            assertEquals("Queued offline (1)", WearPendingMemoQueue.formatPostSyncBanner(dropSummary))
            assertTrue("Audio file must survive disconnect", audioFile.exists())
            assertTrue(
                "Manifest must survive disconnect",
                WearPendingMemoQueue.manifestFileForTransfer(pendingDir, "wear_keep").exists()
            )
        }

        // Second attempt: phone rejects commit (accepted = false) -> memo MUST still remain on disk
        run {
            val watchOut = PipedOutputStream()
            val phoneIn = PipedInputStream(watchOut, 65_536)
            val phoneOut = PipedOutputStream()
            val watchIn = PipedInputStream(phoneOut, 65_536)

            val rejectingServer = Thread({
                val reassembler = WearTransferReassembler()
                try {
                    while (true) {
                        val frame = WearTransferProtocol.readFrame(phoneIn) ?: break
                        when (frame.type) {
                            WearTransferProtocol.TYPE_MEMO_MANIFEST ->
                                reassembler.begin(WearTransferProtocol.decodeManifest(frame))
                            WearTransferProtocol.TYPE_MEMO_CHUNK ->
                                reassembler.appendChunk(WearTransferProtocol.decodeChunk(frame))
                            WearTransferProtocol.TYPE_MEMO_COMMIT -> {
                                val txId = WearTransferProtocol.decodeCommit(frame)
                                reassembler.commit(txId)
                                WearTransferProtocol.writeFrame(
                                    phoneOut,
                                    WearTransferProtocol.encodeAck(
                                        WearMemoAck(transferId = txId, accepted = false, reason = "disk_full")
                                    )
                                )
                            }
                        }
                    }
                } finally {
                    runCatching { phoneOut.close() }
                    runCatching { phoneIn.close() }
                }
            }, "test-rejecting-server")
            rejectingServer.start()

            val rejectSummary = try {
                WearPendingMemoQueue.drainQueueOverStream(pendingDir, watchIn, watchOut)
            } finally {
                runCatching { watchOut.close() }
                runCatching { watchIn.close() }
                rejectingServer.join(5_000L)
            }

            assertEquals(1, rejectSummary.attempted)
            assertEquals(0, rejectSummary.synced)
            assertEquals(1, rejectSummary.remaining)
            assertTrue("Rejected transfer must not delete wrist memo", audioFile.exists())
        }

        // Third attempt: phone reconnects and accepts -> queue drains cleanly to 0
        run {
            val watchOut = PipedOutputStream()
            val phoneIn = PipedInputStream(watchOut, 65_536)
            val phoneOut = PipedOutputStream()
            val watchIn = PipedInputStream(phoneOut, 65_536)

            val acceptingServer = Thread({
                val reassembler = WearTransferReassembler()
                try {
                    while (true) {
                        val frame = WearTransferProtocol.readFrame(phoneIn) ?: break
                        when (frame.type) {
                            WearTransferProtocol.TYPE_MEMO_MANIFEST ->
                                reassembler.begin(WearTransferProtocol.decodeManifest(frame))
                            WearTransferProtocol.TYPE_MEMO_CHUNK ->
                                reassembler.appendChunk(WearTransferProtocol.decodeChunk(frame))
                            WearTransferProtocol.TYPE_MEMO_COMMIT -> {
                                val txId = WearTransferProtocol.decodeCommit(frame)
                                reassembler.commit(txId)
                                WearTransferProtocol.writeFrame(
                                    phoneOut,
                                    WearTransferProtocol.encodeAck(WearMemoAck(transferId = txId, accepted = true))
                                )
                            }
                        }
                    }
                } finally {
                    runCatching { phoneOut.close() }
                    runCatching { phoneIn.close() }
                }
            }, "test-accepting-server")
            acceptingServer.start()

            val okSummary = try {
                WearPendingMemoQueue.drainQueueOverStream(pendingDir, watchIn, watchOut)
            } finally {
                runCatching { watchOut.close() }
                runCatching { watchIn.close() }
                acceptingServer.join(5_000L)
            }

            assertEquals(1, okSummary.synced)
            assertEquals(0, okSummary.remaining)
            assertFalse(audioFile.exists())
        }
    }
}
