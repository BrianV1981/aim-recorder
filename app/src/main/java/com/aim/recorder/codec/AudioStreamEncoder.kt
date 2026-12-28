package com.aim.recorder.codec

import com.aim.recorder.storage.AudioCodecProfile
import java.io.File

data class EncodedAudioResult(
    val file: File,
    val durationMs: Long,
    val bytesWritten: Long,
    val sha256: String,
    val codec: AudioCodecProfile,
    val bitrateBps: Int,
    val sampleRateHz: Int
)

/**
 * Pure-JVM streaming PCM-16 audio encoder contract.
 */
interface AudioStreamEncoder {
    val codecProfile: AudioCodecProfile
    val sampleRateHz: Int
    val bitrateBps: Int

    fun start(outputFile: File)
    fun encodePcm16(samples: ShortArray, length: Int = samples.size)
    fun finish(): EncodedAudioResult
    fun abort()
}
