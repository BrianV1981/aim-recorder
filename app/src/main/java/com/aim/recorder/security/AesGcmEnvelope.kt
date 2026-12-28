package com.aim.recorder.security

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-JVM client-side AES-256-GCM authenticated encryption envelope for zero-trust standalone
 * cloud exports (WebDAV / S3-Compatible).
 *
 * Wire layout:
 *   [0..4]   MAGIC ("AIMV1", 5 bytes)
 *   [5]      VERSION (0x01, 1 byte)
 *   [6..21]  PBKDF2 salt (16 bytes)
 *   [22..33] GCM IV / nonce (12 bytes)
 *   [34..]   AES-256-GCM ciphertext + 128-bit authentication tag
 *
 * The 34-byte header is bound as GCM Additional Authenticated Data (AAD), so any tampering with
 * header bytes, salt, IV, or ciphertext fails authentication deterministically.
 */
object AesGcmEnvelope {

    private val MAGIC = byteArrayOf('A'.code.toByte(), 'I'.code.toByte(), 'M'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte())
    private const val VERSION_1: Byte = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val HEADER_BYTES = 5 + 1 + SALT_BYTES + IV_BYTES // 34 bytes
    private const val GCM_TAG_BITS = 128
    private const val KEY_BITS = 256
    const val DEFAULT_PBKDF2_ITERATIONS = 120_000

    private val secureRandom = SecureRandom()

    fun encrypt(
        plaintext: ByteArray,
        passphrase: String,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS
    ): ByteArray {
        require(passphrase.isNotEmpty()) { "Encryption passphrase must not be empty" }
        require(iterations >= 1_000) { "PBKDF2 iterations must be >= 1000" }

        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val key = deriveKey(passphrase, salt, iterations)

        val header = ByteArray(HEADER_BYTES)
        System.arraycopy(MAGIC, 0, header, 0, MAGIC.size)
        header[5] = VERSION_1
        System.arraycopy(salt, 0, header, 6, SALT_BYTES)
        System.arraycopy(iv, 0, header, 6 + SALT_BYTES, IV_BYTES)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(header)
        val ciphertextWithTag = cipher.doFinal(plaintext)

        val envelope = ByteArray(HEADER_BYTES + ciphertextWithTag.size)
        System.arraycopy(header, 0, envelope, 0, HEADER_BYTES)
        System.arraycopy(ciphertextWithTag, 0, envelope, HEADER_BYTES, ciphertextWithTag.size)
        return envelope
    }

    fun decrypt(
        envelope: ByteArray,
        passphrase: String,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS
    ): ByteArray {
        require(passphrase.isNotEmpty()) { "Decryption passphrase must not be empty" }
        if (envelope.size <= HEADER_BYTES + (GCM_TAG_BITS / 8)) {
            throw SecurityException("Encrypted envelope is truncated or invalid")
        }
        for (i in MAGIC.indices) {
            if (envelope[i] != MAGIC[i]) {
                throw SecurityException("Invalid AIMV1 envelope magic header")
            }
        }
        if (envelope[5] != VERSION_1) {
            throw SecurityException("Unsupported AIMV1 envelope version: ${envelope[5]}")
        }

        val header = envelope.copyOfRange(0, HEADER_BYTES)
        val salt = envelope.copyOfRange(6, 6 + SALT_BYTES)
        val iv = envelope.copyOfRange(6 + SALT_BYTES, HEADER_BYTES)
        val key = deriveKey(passphrase, salt, iterations)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(header)
        return cipher.doFinal(envelope, HEADER_BYTES, envelope.size - HEADER_BYTES)
    }

    fun isEncryptedEnvelope(bytes: ByteArray): Boolean {
        if (bytes.size <= HEADER_BYTES) return false
        for (i in MAGIC.indices) {
            if (bytes[i] != MAGIC[i]) return false
        }
        return bytes[5] == VERSION_1
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
