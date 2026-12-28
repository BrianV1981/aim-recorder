package com.aim.recorder.codec

import android.os.Build
import com.aim.recorder.storage.AudioCodecProfile

/**
 * Resolves the concrete [AudioStreamEncoder] for the user's selected codec profile,
 * gracefully degrading Opus to AAC-LC on API < 29 or unsupported sample rates.
 */
object AudioEncoderFactory {

    fun create(
        requested: AudioCodecProfile,
        sampleRateHz: Int
    ): AudioStreamEncoder {
        return when (requested) {
            AudioCodecProfile.FLAC_LOSSLESS -> FlacEncoder(
                sampleRateHz = sampleRateHz
            )

            AudioCodecProfile.OPUS_OGG -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    sampleRateHz in OpusOggEncoder.SUPPORTED_OPUS_RATES
                ) {
                    OpusOggEncoder(
                        sampleRateHz = sampleRateHz,
                        bitrateBps = AudioCodecProfile.OPUS_OGG.defaultBitrateBps
                    )
                } else {
                    AacM4aEncoder(
                        sampleRateHz = sampleRateHz,
                        bitrateBps = AudioCodecProfile.AAC_M4A.defaultBitrateBps
                    )
                }
            }

            AudioCodecProfile.AAC_M4A,
            AudioCodecProfile.AMR_COMPAT -> AacM4aEncoder(
                sampleRateHz = sampleRateHz,
                bitrateBps = AudioCodecProfile.AAC_M4A.defaultBitrateBps
            )
        }
    }
}
