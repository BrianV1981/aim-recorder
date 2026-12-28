package com.aim.recorder.wear.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class WearTransferProtocolTest {

    @Test
    fun framesAndReassemblesChunkedAudioTransferWithExactSha256AndCrc32() {
        val audioPayload = ByteArray(40_000) { idx -> ((idx * 31) and 0xFF).toByte() }
        val sha256 = WearTransferProtocol.sha256Hex(audioPayload)
        val manifest = WearMemoManifest(
            transferId = "watch-tx-001",
            watchDeviceName = "Galaxy Watch 6",
            startedAtEpochMs = 1798470000000L,
            durationMs = 18_500L,
            audioSha256 = sha256,
            totalBytes = audioPayload.size.toLong(),
            bookmarks = listOf(
                WearBookmarkDto(offsetMs = 4_200L, label = "Wrist Mark #1", createdAtIso = "2026-12-28T15:00:04Z")
            )
        )

        val wireOut = ByteArrayOutputStream()
        WearTransferProtocol.writeFrame(wireOut, WearTransferProtocol.encodeManifest(manifest))
        WearTransferProtocol.chunkAudioBytes(audioPayload, chunkSize = 8_192).forEach { chunkFrame ->
            WearTransferProtocol.writeFrame(wireOut, chunkFrame)
        }
        WearTransferProtocol.writeFrame(wireOut, WearTransferProtocol.encodeCommit(manifest.transferId))

        val wireIn = ByteArrayInputStream(wireOut.toByteArray())
        val reassembler = WearTransferReassembler()

        var committed: Pair<WearMemoManifest, ByteArray>? = null
        while (true) {
            val frame = WearTransferProtocol.readFrame(wireIn) ?: break
            when (frame.type) {
                WearTransferProtocol.TYPE_MEMO_MANIFEST -> reassembler.begin(WearTransferProtocol.decodeManifest(frame))
                WearTransferProtocol.TYPE_MEMO_CHUNK -> reassembler.appendChunk(WearTransferProtocol.decodeChunk(frame))
                WearTransferProtocol.TYPE_MEMO_COMMIT -> committed = reassembler.commit(WearTransferProtocol.decodeCommit(frame))
            }
        }

        assertTrue(committed != null)
        assertEquals(manifest, committed!!.first)
        assertArrayEquals(audioPayload, committed.second)
        assertNull(WearTransferProtocol.readFrame(wireIn))
    }

    @Test
    fun detectsCorruptedFrameCrcAndRoundTripsRemoteControlCommands() {
        val cmdFrame = WearTransferProtocol.encodeRemoteCommand(
            command = WearRemoteCommand.ADD_BOOKMARK,
            label = "Watch Tap"
        )
        val out = ByteArrayOutputStream()
        WearTransferProtocol.writeFrame(out, cmdFrame)
        val goodBytes = out.toByteArray()

        val decoded = WearTransferProtocol.decodeRemoteCommand(
            WearTransferProtocol.readFrame(ByteArrayInputStream(goodBytes))!!
        )
        assertEquals(WearRemoteCommand.ADD_BOOKMARK, decoded.command)
        assertEquals("Watch Tap", decoded.label)

        // Flip 1 bit in payload -> CRC-32 validation MUST reject!
        val corrupted = goodBytes.copyOf()
        corrupted[10] = (corrupted[10].toInt() xor 0x01).toByte()
        var crcFailed = false
        try {
            WearTransferProtocol.readFrame(ByteArrayInputStream(corrupted))
        } catch (_: IllegalStateException) {
            crcFailed = true
        }
        assertTrue("Corrupted frame payload must fail CRC-32 check", crcFailed)
    }
}
