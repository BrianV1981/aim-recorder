package com.aim.recorder.codec

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import com.aim.recorder.storage.AudioCodecProfile
import com.aim.recorder.storage.SidecarStorageContract
import java.io.File
import java.nio.ByteOrder

/**
 * Hardware-accelerated AAC-LC (.m4a) streaming encoder powered by MediaCodec + MediaMuxer.
 *
 * Locked default profile: 48 kbps, 32 kHz mono AAC-LC. Writes into a sibling .tmp file and
 * atomically renames on finish() so external sync engines never observe partial containers.
 */
class AacM4aEncoder(
    override val sampleRateHz: Int = AudioCodecProfile.AAC_M4A.defaultSampleRateHz,
    override val bitrateBps: Int = AudioCodecProfile.AAC_M4A.defaultBitrateBps
) : AudioStreamEncoder {

    override val codecProfile: AudioCodecProfile = AudioCodecProfile.AAC_M4A

    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var trackIndex: Int = -1
    private var muxerStarted: Boolean = false

    private var targetFile: File? = null
    private var tempFile: File? = null
    private var totalSamplesEncoded: Long = 0L
    private var started: Boolean = false

    private val bufferInfo = MediaCodec.BufferInfo()
    private var pcmByteScratch = ByteArray(0)

    override fun start(outputFile: File) {
        check(!started) { "AacM4aEncoder is already started" }

        val parent = outputFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }

        val tmp = File(parent ?: File("."), "${outputFile.name}.tmp")
        if (tmp.exists()) tmp.delete()

        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            sampleRateHz,
            1
        ).apply {
            setInteger(
                MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }

        val createdCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            createdCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            createdCodec.start()
            val createdMuxer = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            codec = createdCodec
            muxer = createdMuxer
            targetFile = outputFile
            tempFile = tmp
            trackIndex = -1
            muxerStarted = false
            totalSamplesEncoded = 0L
            started = true
        } catch (t: Throwable) {
            runCatching { createdCodec.stop() }
            runCatching { createdCodec.release() }
            runCatching { tmp.delete() }
            throw t
        }
    }

    override fun encodePcm16(samples: ShortArray, length: Int) {
        if (!started || length <= 0) return
        val activeCodec = codec ?: return
        val count = length.coerceAtMost(samples.size)
        val totalBytes = count * 2

        if (pcmByteScratch.size < totalBytes) {
            pcmByteScratch = ByteArray(totalBytes)
        }

        // Convert PCM-16 shorts to little-endian bytes expected by Android MediaCodec.
        for (i in 0 until count) {
            val s = samples[i].toInt()
            pcmByteScratch[i * 2] = (s and 0xFF).toByte()
            pcmByteScratch[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }

        var byteOffset = 0
        while (byteOffset < totalBytes) {
            val inputIndex = activeCodec.dequeueInputBuffer(INPUT_TIMEOUT_US)
            if (inputIndex >= 0) {
                val inputBuffer = activeCodec.getInputBuffer(inputIndex) ?: continue
                inputBuffer.clear()
                inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
                val toWrite = (totalBytes - byteOffset).coerceAtMost(inputBuffer.capacity())
                val alignedWrite = toWrite - (toWrite % 2)
                if (alignedWrite > 0) {
                    inputBuffer.put(pcmByteScratch, byteOffset, alignedWrite)
                    val ptsUs = (totalSamplesEncoded * 1_000_000L) / sampleRateHz.toLong()
                    activeCodec.queueInputBuffer(inputIndex, 0, alignedWrite, ptsUs, 0)
                    totalSamplesEncoded += (alignedWrite / 2).toLong()
                    byteOffset += alignedWrite
                } else {
                    activeCodec.queueInputBuffer(inputIndex, 0, 0, 0L, 0)
                    break
                }
            }
            drainOutput(endOfStream = false)
        }
    }

    override fun finish(): EncodedAudioResult {
        check(started) { "AacM4aEncoder has not been started" }
        val activeCodec = codec
        val outFile = requireNotNull(targetFile)
        val tmpFile = requireNotNull(tempFile)

        try {
            if (activeCodec != null && totalSamplesEncoded > 0L) {
                val ptsUs = (totalSamplesEncoded * 1_000_000L) / sampleRateHz.toLong()
                var queuedEos = false
                for (attempt in 0 until 20) {
                    val inputIndex = activeCodec.dequeueInputBuffer(EOS_TIMEOUT_US)
                    if (inputIndex >= 0) {
                        activeCodec.queueInputBuffer(
                            inputIndex,
                            0,
                            0,
                            ptsUs,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        queuedEos = true
                        break
                    }
                    drainOutput(endOfStream = false)
                }
                if (queuedEos) {
                    drainOutput(endOfStream = true)
                }
            }
        } finally {
            releaseResources()
        }

        val durationMs = if (sampleRateHz > 0) {
            (totalSamplesEncoded * 1_000L) / sampleRateHz.toLong()
        } else {
            0L
        }

        if (!tmpFile.exists() || tmpFile.length() == 0L) {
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

        if (outFile.exists()) outFile.delete()
        if (!tmpFile.renameTo(outFile)) {
            tmpFile.copyTo(outFile, overwrite = true)
            tmpFile.delete()
        }

        val sha256 = SidecarStorageContract.computeSha256Hex(outFile)
        return EncodedAudioResult(
            file = outFile,
            durationMs = durationMs,
            bytesWritten = outFile.length(),
            sha256 = sha256,
            codec = codecProfile,
            bitrateBps = bitrateBps,
            sampleRateHz = sampleRateHz
        )
    }

    override fun abort() {
        releaseResources()
        tempFile?.let { runCatching { it.delete() } }
        tempFile = null
        targetFile = null
    }

    private fun drainOutput(endOfStream: Boolean) {
        val activeCodec = codec ?: return
        val activeMuxer = muxer ?: return

        var idleRounds = 0
        while (true) {
            val outIndex = activeCodec.dequeueOutputBuffer(
                bufferInfo,
                if (endOfStream) EOS_TIMEOUT_US else 0L
            )
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) break
                    idleRounds++
                    if (idleRounds >= 25) break
                }

                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxerStarted) {
                        trackIndex = activeMuxer.addTrack(activeCodec.outputFormat)
                        activeMuxer.start()
                        muxerStarted = true
                    }
                }

                outIndex >= 0 -> {
                    val encodedData = activeCodec.getOutputBuffer(outIndex)
                    val isCodecConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (!isCodecConfig && bufferInfo.size > 0 && encodedData != null && muxerStarted) {
                        encodedData.position(bufferInfo.offset)
                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                        activeMuxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                    }
                    val sawEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    activeCodec.releaseOutputBuffer(outIndex, false)
                    if (sawEos) break
                }
            }
        }
    }

    private fun releaseResources() {
        codec?.let { c ->
            runCatching { c.stop() }
            runCatching { c.release() }
        }
        codec = null

        muxer?.let { m ->
            if (muxerStarted) {
                runCatching { m.stop() }
            }
            runCatching { m.release() }
        }
        muxer = null
        muxerStarted = false
        trackIndex = -1
        started = false
    }

    companion object {
        private const val INPUT_TIMEOUT_US = 10_000L
        private const val EOS_TIMEOUT_US = 25_000L
    }
}
