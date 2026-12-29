package com.aim.recorder.security

import java.nio.charset.StandardCharsets
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure-JVM boundary for sealing and unsealing sensitive credentials at rest
 * (such as WebDAV passwords, S3 secret keys, and client-side sync passphrases)
 * inside RecordingSettingsStore without introducing Android framework imports.
 */
interface SecretProtector {
    fun protect(plaintext: String): String
    fun unprotect(stored: String): String

    companion object {
        const val ENVELOPE_PREFIX = "aimks1:"

        fun isProtectedValue(value: String): Boolean = value.startsWith(ENVELOPE_PREFIX)
    }
}

/**
 * Default pure-JVM passthrough implementation used when no hardware keystore is injected.
 */
object NoOpSecretProtector : SecretProtector {
    override fun protect(plaintext: String): String = plaintext
    override fun unprotect(stored: String): String = stored
}

/**
 * Pure-JVM AES-256-GCM credential wrapper compatible with both standard JCA SecretKeys
 * (in pure-JVM unit tests) and non-exportable AndroidKeyStore hardware-backed SecretKeys.
 *
 * Uses provider-generated IVs (`cipher.init(ENCRYPT_MODE, key)` + `cipher.iv`) so
 * AndroidKeyStore's mandatory randomized-encryption enforcement succeeds without
 * `Caller-provided IV not permitted` exceptions.
 *
 * Wire layout inside `aimks1:<base64>`:
 *   [0]            IV length in bytes (typically 12)
 *   [1..ivLen]     GCM IV
 *   [1+ivLen..]    AES-GCM ciphertext + 128-bit tag (AAD = "aim-recorder-config-secret-v1")
 */
class AesGcmSecretProtector(
    private val keyProvider: () -> SecretKey
) : SecretProtector {

    override fun protect(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        if (SecretProtector.isProtectedValue(plaintext)) return plaintext

        val key = keyProvider()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        require(iv != null && iv.size in 12..16) { "Invalid GCM IV length from provider" }
        cipher.updateAAD(AAD_BYTES)
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))

        val packed = ByteArray(1 + iv.size + ciphertext.size)
        packed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, packed, 1, iv.size)
        System.arraycopy(ciphertext, 0, packed, 1 + iv.size, ciphertext.size)
        return SecretProtector.ENVELOPE_PREFIX + WebDavSyncDestination.encodeBase64(packed)
    }

    override fun unprotect(stored: String): String {
        if (stored.isEmpty()) return ""
        if (!SecretProtector.isProtectedValue(stored)) {
            // Legacy v0.6-v1.1.0 plaintext value: return as-is so RecordingSettingsStore can migrate it.
            return stored
        }

        val b64 = stored.removePrefix(SecretProtector.ENVELOPE_PREFIX)
        val packed = decodeBase64(b64)
        if (packed.size < 2 + 12 + (GCM_TAG_BITS / 8)) {
            throw SecurityException("Truncated aimks1 secret envelope")
        }
        val ivLen = packed[0].toInt() and 0xFF
        if (ivLen !in 12..16 || packed.size <= 1 + ivLen + (GCM_TAG_BITS / 8)) {
            throw SecurityException("Malformed aimks1 IV header")
        }
        val iv = packed.copyOfRange(1, 1 + ivLen)
        val ciphertext = packed.copyOfRange(1 + ivLen, packed.size)

        val key = keyProvider()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(AAD_BYTES)
        val plainBytes = cipher.doFinal(ciphertext)
        return String(plainBytes, StandardCharsets.UTF_8)
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private val AAD_BYTES = "aim-recorder-config-secret-v1".toByteArray(StandardCharsets.UTF_8)

        internal fun decodeBase64(encoded: String): ByteArray {
            val clean = encoded.trim()
            if (clean.isEmpty()) return ByteArray(0)
            if (clean.length % 4 != 0) {
                throw SecurityException("Invalid Base64 length in aimks1 secret envelope")
            }
            val pad = when {
                clean.endsWith("==") -> 2
                clean.endsWith("=") -> 1
                else -> 0
            }
            val outLen = (clean.length / 4) * 3 - pad
            val out = ByteArray(outLen)
            var outIdx = 0
            var i = 0
            while (i < clean.length) {
                val c0 = base64Index(clean[i])
                val c1 = base64Index(clean[i + 1])
                val c2 = if (clean[i + 2] == '=') 0 else base64Index(clean[i + 2])
                val c3 = if (clean[i + 3] == '=') 0 else base64Index(clean[i + 3])
                val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
                if (outIdx < outLen) out[outIdx++] = ((triple ushr 16) and 0xFF).toByte()
                if (outIdx < outLen) out[outIdx++] = ((triple ushr 8) and 0xFF).toByte()
                if (outIdx < outLen) out[outIdx++] = (triple and 0xFF).toByte()
                i += 4
            }
            return out
        }

        private fun base64Index(ch: Char): Int = when (ch) {
            in 'A'..'Z' -> ch - 'A'
            in 'a'..'z' -> ch - 'a' + 26
            in '0'..'9' -> ch - '0' + 52
            '+' -> 62
            '/' -> 63
            else -> throw SecurityException("Invalid Base64 character '$ch' in aimks1 envelope")
        }
    }
}
