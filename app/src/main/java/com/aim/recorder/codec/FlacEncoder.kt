package com.aim.recorder.codec

import com.aim.recorder.storage.AudioCodecProfile
import com.aim.recorder.storage.SidecarStorageContract
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Pure-JVM RFC 9639 lossless native FLAC (.flac) streaming encoder for 16-bit mono PCM.
 *
 * Uses CONSTANT subframes for silent/uniform blocks and bit-exact VERBATIM subframes for active
 * audio with exact RFC 9639 CRC-8 headers, CRC-16 footers, and patched STREAMINFO MD5 + sample
 * counts. Zero OEM MediaMuxer quirks, works identically on API 24-36 and pure-JVM unit tests.
 */
class FlacEncoder(
    override val sampleRateHz: Int = AudioCodecProfile.FLAC_LOSSLESS.defaultSampleRateHz,
    override val bitrateBps: Int = sampleRateHz * 16
) : AudioStreamEncoder {

    override val codecProfile: AudioCodecProfile = AudioCodecProfile.FLAC_LOSSLESS

    private var targetFile: File? = null
    private var tempFile: File? = null
    private var outStream: BufferedOutputStream? = null

    private val blockBuffer = ShortArray(BLOCK_SIZE)
    private var blockFill: Int = 0
    private var frameIndex: Long = 0L
    private var totalSamplesEncoded: Long = 0L
    private var minBlockSizeSeen: Int = Int.MAX_VALUE
    private var maxBlockSizeSeen: Int = 0
    private var minFrameSizeSeen: Int = Int.MAX_VALUE
    private var maxFrameSizeSeen: Int = 0
    private var started: Boolean = false

    private val md5: MessageDigest = MessageDigest.getInstance("MD5")
    private val frameScratch = ByteArrayOutputStream(BLOCK_SIZE * 2 + 32)
    private val pcmMd5Scratch = ByteArray(BLOCK_SIZE * 2)

    override fun start(outputFile: File) {
        check(!started) { "FlacEncoder is already started" }
        require(sampleRateHz in 1..655_350) { "Unsupported FLAC sample rate: $sampleRateHz" }

        val parent = outputFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(parent ?: File("."), "${outputFile.name}.tmp")
        if (tmp.exists()) tmp.delete()

        val bos = BufferedOutputStream(FileOutputStream(tmp), 32_768)
        // Write 4-byte "fLaC" magic + 38-byte placeholder STREAMINFO metadata block (patched in finish()).
        bos.write(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))
        bos.write(ByteArray(STREAMINFO_TOTAL_BYTES))

        targetFile = outputFile
        tempFile = tmp
        outStream = bos
        blockFill = 0
        frameIndex = 0L
        totalSamplesEncoded = 0L
        minBlockSizeSeen = Int.MAX_VALUE
        maxBlockSizeSeen = 0
        minFrameSizeSeen = Int.MAX_VALUE
        maxFrameSizeSeen = 0
        md5.reset()
        started = true
    }

    override fun encodePcm16(samples: ShortArray, length: Int) {
        if (!started || length <= 0) return
        val count = length.coerceAtMost(samples.size)
        var offset = 0
        while (offset < count) {
            val space = BLOCK_SIZE - blockFill
            val toCopy = minOf(space, count - offset)
            System.arraycopy(samples, offset, blockBuffer, blockFill, toCopy)
            blockFill += toCopy
            offset += toCopy
            if (blockFill == BLOCK_SIZE) {
                emitFrame(blockBuffer, BLOCK_SIZE)
                blockFill = 0
            }
        }
    }

    override fun finish(): EncodedAudioResult {
        check(started) { "FlacEncoder has not been started" }
        val outFile = requireNotNull(targetFile)
        val tmpFile = requireNotNull(tempFile)

        try {
            if (blockFill > 0) {
                emitFrame(blockBuffer, blockFill)
                blockFill = 0
            }
            outStream?.flush()
            outStream?.close()
            outStream = null
        } finally {
            started = false
        }

        if (totalSamplesEncoded <= 0L || !tmpFile.exists()) {
            runCatching { tmpFile.delete() }
            return EncodedAudioResult(
                file = outFile,
                durationMs = 0L,
                bytesWritten = 0L,
                sha256 = "0".repeat(64),
                codec = codecProfile,
                bitrateBps = bitrateBps,
                sampleRateHz = sampleRateHz
            )
        }

        patchStreamInfoHeader(tmpFile)

        if (outFile.exists()) outFile.delete()
        if (!tmpFile.renameTo(outFile)) {
            tmpFile.copyTo(outFile, overwrite = true)
            tmpFile.delete()
        }

        val durationMs = (totalSamplesEncoded * 1_000L) / sampleRateHz.toLong()
        val effectiveBitrate = if (durationMs > 0L) {
            ((outFile.length() * 8_000L) / durationMs).toInt().coerceAtLeast(1)
        } else {
            bitrateBps
        }
        val sha256 = SidecarStorageContract.computeSha256Hex(outFile)

        return EncodedAudioResult(
            file = outFile,
            durationMs = durationMs,
            bytesWritten = outFile.length(),
            sha256 = sha256,
            codec = codecProfile,
            bitrateBps = effectiveBitrate,
            sampleRateHz = sampleRateHz
        )
    }

    override fun abort() {
        runCatching { outStream?.close() }
        outStream = null
        started = false
        tempFile?.let { runCatching { it.delete() } }
        tempFile = null
        targetFile = null
    }

    private fun emitFrame(samples: ShortArray, blockSize: Int) {
        val stream = outStream ?: return

        // Update raw little-endian PCM MD5 per RFC 9639 §8.2.
        for (i in 0 until blockSize) {
            val s = samples[i].toInt()
            pcmMd5Scratch[i * 2] = (s and 0xFF).toByte()
            pcmMd5Scratch[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        md5.update(pcmMd5Scratch, 0, blockSize * 2)

        frameScratch.reset()
        // Sync code (14 bits: 0x3FFE) + reserved (0) + fixed blocking strategy (0) -> 0xFF 0xF8
        frameScratch.write(0xFF)
        frameScratch.write(0xF8)

        val blockSizeCode = when {
            blockSize == 4096 -> 0x0C
            blockSize <= 256 -> 0x06
            else -> 0x07
        }
        val sampleRateCode = when (sampleRateHz) {
            8_000 -> 0x03
            16_000 -> 0x04
            22_050 -> 0x05
            24_000 -> 0x06
            32_000 -> 0x07
            44_100 -> 0x09
            48_000 -> 0x0A
            else -> 0x0D
        }
        frameScratch.write((blockSizeCode shl 4) or sampleRateCode)

        // Channel assignment = 0000 (1ch mono), sample size = 100 (16-bit), reserved = 0 -> 0x08
        frameScratch.write(0x08)

        writeUtf8Number(frameScratch, frameIndex)

        if (blockSizeCode == 0x06) {
            frameScratch.write((blockSize - 1) and 0xFF)
        } else if (blockSizeCode == 0x07) {
            val bs = blockSize - 1
            frameScratch.write((bs ushr 8) and 0xFF)
            frameScratch.write(bs and 0xFF)
        }

        if (sampleRateCode == 0x0D) {
            frameScratch.write((sampleRateHz ushr 8) and 0xFF)
            frameScratch.write(sampleRateHz and 0xFF)
        }

        val headerBytes = frameScratch.toByteArray()
        frameScratch.write(crc8(headerBytes))

        // Check if entire block is constant (e.g., digital silence) -> compact 3-byte CONSTANT subframe.
        val firstSample = samples[0]
        var allEqual = true
        for (i in 1 until blockSize) {
            if (samples[i] != firstSample) {
                allEqual = false
                break
            }
        }

        if (allEqual) {
            // Subframe header: 0 (pad) | 000000 (CONSTANT) | 0 (no wasted bits) = 0x00
            frameScratch.write(0x00)
            val v = firstSample.toInt()
            frameScratch.write((v ushr 8) and 0xFF)
            frameScratch.write(v and 0xFF)
        } else {
            // Subframe header: 0 (pad) | 000001 (VERBATIM) | 0 (no wasted bits) = 0x02
            frameScratch.write(0x02)
            for (i in 0 until blockSize) {
                val v = samples[i].toInt()
                frameScratch.write((v ushr 8) and 0xFF)
                frameScratch.write(v and 0xFF)
            }
        }

        val frameBody = frameScratch.toByteArray()
        val footerCrc16 = crc16(frameBody)
        frameScratch.write((footerCrc16 ushr 8) and 0xFF)
        frameScratch.write(footerCrc16 and 0xFF)

        val completeFrame = frameScratch.toByteArray()
        stream.write(completeFrame)

        frameIndex++
        totalSamplesEncoded += blockSize.toLong()
        if (blockSize < minBlockSizeSeen) minBlockSizeSeen = blockSize
        if (blockSize > maxBlockSizeSeen) maxBlockSizeSeen = blockSize
        if (completeFrame.size < minFrameSizeSeen) minFrameSizeSeen = completeFrame.size
        if (completeFrame.size > maxFrameSizeSeen) maxFrameSizeSeen = completeFrame.size
    }

    private fun patchStreamInfoHeader(file: File) {
        val md5Bytes = md5.digest()
        val minBs = if (minBlockSizeSeen == Int.MAX_VALUE) BLOCK_SIZE else minBlockSizeSeen.coerceIn(16, 65_535)
        val maxBs = maxBlockSizeSeen.coerceIn(minBs, 65_535)
        val minFs = if (minFrameSizeSeen == Int.MAX_VALUE) 0 else minFrameSizeSeen.coerceAtMost(0xFFFFFF)
        val maxFs = maxFrameSizeSeen.coerceAtMost(0xFFFFFF)

        val block = ByteArray(STREAMINFO_TOTAL_BYTES)
        // Metadata block header: is_last=1 (0x80) | type=0 (STREAMINFO), length = 34 (0x000022)
        block[0] = 0x80.toByte()
        block[1] = 0x00
        block[2] = 0x00
        block[3] = 0x22

        // min_blocksize (16), max_blocksize (16)
        block[4] = ((minBs ushr 8) and 0xFF).toByte()
        block[5] = (minBs and 0xFF).toByte()
        block[6] = ((maxBs ushr 8) and 0xFF).toByte()
        block[7] = (maxBs and 0xFF).toByte()

        // min_framesize (24), max_framesize (24)
        block[8] = ((minFs ushr 16) and 0xFF).toByte()
        block[9] = ((minFs ushr 8) and 0xFF).toByte()
        block[10] = (minFs and 0xFF).toByte()
        block[11] = ((maxFs ushr 16) and 0xFF).toByte()
        block[12] = ((maxFs ushr 8) and 0xFF).toByte()
        block[13] = (maxFs and 0xFF).toByte()

        // 64-bit packed: sample_rate (20) | channels-1 (3 -> 0) | bps-1 (5 -> 15) | total_samples (36)
        val packed = ((sampleRateHz.toLong() and 0xFFFFFL) shl 44) or
            (0L shl 41) or
            (15L shl 36) or
            (totalSamplesEncoded and 0xFFFFFFFFFL)
        for (i in 0 until 8) {
            block[14 + i] = ((packed ushr (56 - i * 8)) and 0xFFL).toByte()
        }

        // 16-byte raw PCM MD5 signature
        System.arraycopy(md5Bytes, 0, block, 22, 16)

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(4L)
            raf.write(block)
        }
    }

    companion object {
        const val BLOCK_SIZE: Int = 4_096
        private const val STREAMINFO_TOTAL_BYTES: Int = 38 // 4-byte header + 34-byte body

        internal fun writeUtf8Number(out: ByteArrayOutputStream, value: Long) {
            when {
                value < 0x80L -> {
                    out.write(value.toInt())
                }

                value < 0x800L -> {
                    out.write((0xC0L or (value ushr 6)).toInt())
                    out.write((0x80L or (value and 0x3FL)).toInt())
                }

                value < 0x10000L -> {
                    out.write((0xE0L or (value ushr 12)).toInt())
                    out.write((0x80L or ((value ushr 6) and 0x3FL)).toInt())
                    out.write((0x80L or (value and 0x3FL)).toInt())
                }

                value < 0x200000L -> {
                    out.write((0xF0L or (value ushr 18)).toInt())
                    out.write((0x80L or ((value ushr 12) and 0x3FL)).toInt())
                    out.write((0x80L or ((value ushr 6) and 0x3FL)).toInt())
                    out.write((0x80L or (value and 0x3FL)).toInt())
                }

                else -> {
                    out.write((0xF8L or (value ushr 24)).toInt())
                    out.write((0x80L or ((value ushr 18) and 0x3FL)).toInt())
                    out.write((0x80L or ((value ushr 12) and 0x3FL)).toInt())
                    out.write((0x80L or ((value ushr 6) and 0x3FL)).toInt())
                    out.write((0x80L or (value and 0x3FL)).toInt())
                }
            }
        }

        internal fun crc8(bytes: ByteArray): Int {
            var crc = 0
            for (b in bytes) {
                crc = crc xor (b.toInt() and 0xFF)
                repeat(8) {
                    crc = if ((crc and 0x80) != 0) {
                        ((crc shl 1) xor 0x07) and 0xFF
                    } else {
                        (crc shl 1) and 0xFF
                    }
                }
            }
            return crc
        }

        internal fun crc16(bytes: ByteArray): Int {
            var crc = 0
            for (b in bytes) {
                crc = crc xor ((b.toInt() and 0xFF) shl 8)
                repeat(8) {
                    crc = if ((crc and 0x8000) != 0) {
                        ((crc shl 1) xor 0x8005) and 0xFFFF
                    } else {
                        (crc shl 1) and 0xFFFF
                    }
                }
            }
            return crc
        }
    }
}
