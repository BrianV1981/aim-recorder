package com.aim.recorder.wear

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteOrder

/**
 * Compact hardware AAC-LC (.m4a @ 48 kbps / 32 kHz mono) encoder for offline Wear OS wrist memos.
 */
class WearAacEncoder(
    val sampleRateHz: Int = 32_000,
    val bitrateBps: Int = 48_000
) {
    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var trackIndex: Int = -1
    private var muxerStarted: Boolean = false
    private var totalSamples: Long = 0L
    private var started: Boolean = false
    private var tempFile: File? = null
    private var targetFile: File? = null
    private val bufferInfo = MediaCodec.BufferInfo()
    private var scratch = ByteArray(0)

    fun start(outputFile: File) {
        outputFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val tmp = File(outputFile.parentFile ?: File("."), "${outputFile.name}.tmp")
        if (tmp.exists()) tmp.delete()

        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRateHz, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }

        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        c.start()
        val m = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        codec = c
        muxer = m
        tempFile = tmp
        targetFile = outputFile
        trackIndex = -1
        muxerStarted = false
        totalSamples = 0L
        started = true
    }

    fun encodePcm16(samples: ShortArray, length: Int) {
        if (!started || length <= 0) return
        val activeCodec = codec ?: return
        val totalBytes = length * 2
        if (scratch.size < totalBytes) scratch = ByteArray(totalBytes)
        for (i in 0 until length) {
            val s = samples[i].toInt()
            scratch[i * 2] = (s and 0xFF).toByte()
            scratch[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        var offset = 0
        while (offset < totalBytes) {
            val idx = activeCodec.dequeueInputBuffer(10_000L)
            if (idx >= 0) {
                val buf = activeCodec.getInputBuffer(idx) ?: continue
                buf.clear()
                buf.order(ByteOrder.LITTLE_ENDIAN)
                val toWrite = (totalBytes - offset).coerceAtMost(buf.capacity())
                val aligned = toWrite - (toWrite % 2)
                if (aligned > 0) {
                    buf.put(scratch, offset, aligned)
                    val ptsUs = (totalSamples * 1_000_000L) / sampleRateHz.toLong()
                    activeCodec.queueInputBuffer(idx, 0, aligned, ptsUs, 0)
                    totalSamples += (aligned / 2).toLong()
                    offset += aligned
                } else {
                    activeCodec.queueInputBuffer(idx, 0, 0, 0L, 0)
                    break
                }
            }
            drain(endOfStream = false)
        }
    }

    fun finish(): Pair<File, Long> {
        val out = requireNotNull(targetFile)
        val tmp = requireNotNull(tempFile)
        try {
            val activeCodec = codec
            if (activeCodec != null && totalSamples > 0L) {
                val ptsUs = (totalSamples * 1_000_000L) / sampleRateHz.toLong()
                for (i in 0 until 20) {
                    val idx = activeCodec.dequeueInputBuffer(25_000L)
                    if (idx >= 0) {
                        activeCodec.queueInputBuffer(idx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        drain(endOfStream = true)
                        break
                    }
                    drain(endOfStream = false)
                }
            }
        } finally {
            release()
        }
        val durationMs = (totalSamples * 1_000L) / sampleRateHz.toLong()
        if (tmp.exists() && tmp.length() > 0L) {
            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
            }
        } else {
            runCatching { tmp.delete() }
        }
        return out to durationMs
    }

    fun abort() {
        release()
        tempFile?.let { runCatching { it.delete() } }
    }

    private fun drain(endOfStream: Boolean) {
        val activeCodec = codec ?: return
        val activeMuxer = muxer ?: return
        var idle = 0
        while (true) {
            val outIdx = activeCodec.dequeueOutputBuffer(bufferInfo, if (endOfStream) 25_000L else 0L)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++idle >= 20) break
                }

                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxerStarted) {
                        trackIndex = activeMuxer.addTrack(activeCodec.outputFormat)
                        activeMuxer.start()
                        muxerStarted = true
                    }
                }

                outIdx >= 0 -> {
                    val data = activeCodec.getOutputBuffer(outIdx)
                    val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (!isConfig && bufferInfo.size > 0 && data != null && muxerStarted) {
                        data.position(bufferInfo.offset)
                        data.limit(bufferInfo.offset + bufferInfo.size)
                        activeMuxer.writeSampleData(trackIndex, data, bufferInfo)
                    }
                    val eos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    activeCodec.releaseOutputBuffer(outIdx, false)
                    if (eos) break
                }
            }
        }
    }

    private fun release() {
        codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
        codec = null
        muxer?.let { if (muxerStarted) runCatching { it.stop() }; runCatching { it.release() } }
        muxer = null
        muxerStarted = false
        started = false
    }
}
