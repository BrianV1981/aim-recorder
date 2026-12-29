package com.aim.recorder.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.aim.recorder.storage.RecordingSettingsStore
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Hardware-backed Android Keystore AES-256-GCM SecretProtector and factory for
 * opening RecordingSettingsStore on Android with encrypted at-rest sync secrets.
 */
object AndroidKeystoreSecretProtector {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "aim_recorder_config_master_v1"

    val instance: SecretProtector by lazy {
        AesGcmSecretProtector { getOrCreateMasterKey() }
    }

    fun openSettingsStore(context: Context): RecordingSettingsStore {
        val appContext = context.applicationContext ?: context
        return RecordingSettingsStore(
            configFile = File(appContext.filesDir, RecordingSettingsStore.CONFIG_FILE_NAME),
            secretProtector = instance
        )
    }

    @Synchronized
    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }
}
