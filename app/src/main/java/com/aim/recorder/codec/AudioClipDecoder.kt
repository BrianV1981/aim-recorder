package com.aim.recorder.codec

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.aim.recorder.dsp.AudioClipEditor
import java.io.File
import java.nio.ByteOrder

data class DecodedPcmClip(
    val samples: ShortArray,
    val sampleRateHz: Int,
    val durationMs: Long
)

/**
 * Zero-FFmpeg native Android audio decoder powered by MediaExtractor + MediaCodec.
 * Decodes any supported recording (.m4a, .ogg, .flac, .amr, .wav, .mp3) into mono PCM-16
 * and resamples cleanly to [targetSampleRateHz] when requested for multi-clip splicing.
 */
object AudioClipDecoder {

    private const val TIMEOUT_US = 10_000L

    fun decodeToMonoPcm16(
        file: File,
        targetSampleRateHz: Int? = null
    ): DecodedPcmClip {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            var audioTrackIdx = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    inputFormat = fmt
                    break
                }
            }
            require(audioTrackIdx >= 0 && inputFormat != null) {
                "No audio track found in ${file.name}"
            }

            extractor.selectTrack(audioTrackIdx)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channelCount = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            val created = MediaCodec.createDecoderByType(mime)
            codec = created
            created.configure(inputFormat, null, null, 0)
            created.start()

            val chunks = ArrayList<ShortArray>()
            var totalMonoSamples = 0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = created.dequeueInputBuffer(TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = created.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (sampleSize < 0) {
                            created.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime.coerceAtLeast(0L)
                            created.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = created.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = created.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }

                    outIdx >= 0 -> {
                        val outBuf = created.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val slice = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN)
                            val totalShorts = info.size / 2
                            val frames = totalShorts / channelCount
                            if (frames > 0) {
                                val mono = ShortArray(frames)
                                if (channelCount == 1) {
                                    for (f in 0 until frames) {
                                        mono[f] = slice.short
                                    }
                                } else {
                                    for (f in 0 until frames) {
                                        var sum = 0
                                        for (c in 0 until channelCount) {
                                            sum += slice.short.toInt()
                                        }
                                        mono[f] = (sum / channelCount).toShort()
                                    }
                                }
                                chunks.add(mono)
                                totalMonoSamples += frames
                            }
                        }
                        val sawEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        created.releaseOutputBuffer(outIdx, false)
                        if (sawEos) outputDone = true
                    }
                }
            }

            val merged = ShortArray(totalMonoSamples)
            var pos = 0
            for (c in chunks) {
                System.arraycopy(c, 0, merged, pos, c.size)
                pos += c.size
            }

            val finalRate = targetSampleRateHz ?: sampleRate
            val finalSamples = if (finalRate != sampleRate && merged.isNotEmpty()) {
                AudioClipEditor.resampleLinear(merged, sampleRate, finalRate)
            } else {
                merged
            }

            return DecodedPcmClip(
                samples = finalSamples,
                sampleRateHz = finalRate,
                durationMs = AudioClipEditor.samplesToMs(finalSamples.size, finalRate)
            )
        } finally {
            codec?.let { c ->
                runCatching { c.stop() }
                runCatching { c.release() }
            }
            runCatching { extractor.release() }
        }
    }
}
