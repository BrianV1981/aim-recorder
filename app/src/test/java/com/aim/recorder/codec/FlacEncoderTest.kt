package com.aim.recorder.codec

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.sin

class FlacEncoderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun writesValidRfc9639FlacWithExactStreamInfoMd5AndConstantSilenceCompression() {
        val outFile = File(tempFolder.root, "studio_lossless.flac")
        val sampleRate = 32_000
        val encoder = FlacEncoder(sampleRateHz = sampleRate)
        encoder.start(outFile)

        // Block 1: 4096 samples of pure silence -> should compress via CONSTANT subframe (~13 bytes).
        val silence = ShortArray(FlacEncoder.BLOCK_SIZE)
        // Block 2: 2048 samples of 440 Hz sine wave -> bit-exact VERBATIM subframe.
        val tone = ShortArray(2048) { i ->
            (sin(2.0 * PI * 440.0 * i / sampleRate) * 16_000.0).toInt().toShort()
        }

        encoder.encodePcm16(silence, silence.size)
        encoder.encodePcm16(tone, tone.size)
        val result = encoder.finish()

        assertTrue(outFile.exists())
        assertEquals(6144L * 1_000L / sampleRate.toLong(), result.durationMs)
        assertEquals(64, result.sha256.length)

        val bytes = outFile.readBytes()
        // Magic "fLaC"
        assertEquals("fLaC", String(bytes, 0, 4, Charsets.US_ASCII))
        // STREAMINFO header: is_last=1, type=0, length=34
        assertEquals(0x80.toByte(), bytes[4])
        assertEquals(0x22.toByte(), bytes[7])

        // Verify sample rate (20 bits), channels=1, bps=16, totalSamples=6144 in bytes 18..25.
        var packed = 0L
        for (i in 0 until 8) {
            packed = (packed shl 8) or (bytes[18 + i].toLong() and 0xFFL)
        }
        val parsedRate = (packed ushr 44) and 0xFFFFFL
        val parsedChannels = ((packed ushr 41) and 0x7L) + 1L
        val parsedBps = ((packed ushr 36) and 0x1FL) + 1L
        val parsedTotalSamples = packed and 0xFFFFFFFFFL
        assertEquals(32_000L, parsedRate)
        assertEquals(1L, parsedChannels)
        assertEquals(16L, parsedBps)
        assertEquals(6_144L, parsedTotalSamples)

        // Verify raw little-endian PCM MD5 matches STREAMINFO bytes 26..41.
        val expectedMd5 = MessageDigest.getInstance("MD5").apply {
            val raw = ByteArray((silence.size + tone.size) * 2)
            var p = 0
            for (s in silence) {
                raw[p++] = (s.toInt() and 0xFF).toByte()
                raw[p++] = ((s.toInt() ushr 8) and 0xFF).toByte()
            }
            for (s in tone) {
                raw[p++] = (s.toInt() and 0xFF).toByte()
                raw[p++] = ((s.toInt() ushr 8) and 0xFF).toByte()
            }
            update(raw)
        }.digest()
        val storedMd5 = bytes.copyOfRange(26, 42)
        assertArrayEquals(expectedMd5, storedMd5)

        // Verify Frame 0 starts with 0xFF 0xF8 right after 42-byte header and uses CONSTANT compression
        // (total file size is far smaller than raw 12,288 bytes because silence block compressed to ~12 bytes!).
        assertEquals(0xFF.toByte(), bytes[42])
        assertEquals(0xF8.toByte(), bytes[43])
        assertTrue("Silence block should compress compactly", bytes.size < 5_000)
    }
}
