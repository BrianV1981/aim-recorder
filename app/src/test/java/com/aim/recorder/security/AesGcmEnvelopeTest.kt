package com.aim.recorder.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import javax.crypto.AEADBadTagException

class AesGcmEnvelopeTest {

    @Test
    fun roundTripsClientSideAes256GcmEnvelopeAndRejectsWrongPassphraseOrTampering() {
        val plaintext = "CONFIDENTIAL CALL RECORDING PAYLOAD · SOVEREIGN VAULT TEST".toByteArray(StandardCharsets.UTF_8)
        val passphrase = "correct-horse-battery-staple"

        // Use 5,000 PBKDF2 iterations in unit tests for snappy execution while testing exact same cipher path.
        val encrypted1 = AesGcmEnvelope.encrypt(plaintext, passphrase, iterations = 5_000)
        val encrypted2 = AesGcmEnvelope.encrypt(plaintext, passphrase, iterations = 5_000)

        assertTrue(AesGcmEnvelope.isEncryptedEnvelope(encrypted1))
        assertFalse("Fresh random salt + IV must yield distinct ciphertexts", encrypted1.contentEquals(encrypted2))

        val decrypted = AesGcmEnvelope.decrypt(encrypted1, passphrase, iterations = 5_000)
        assertArrayEquals(plaintext, decrypted)

        // Wrong passphrase must fail GCM authentication.
        var wrongKeyFailed = false
        try {
            AesGcmEnvelope.decrypt(encrypted1, "wrong-passphrase", iterations = 5_000)
        } catch (_: AEADBadTagException) {
            wrongKeyFailed = true
        }
        assertTrue("Wrong passphrase must fail AEAD authentication", wrongKeyFailed)

        // Flipping 1 bit in ciphertext must fail GCM authentication.
        val tamperedCipher = encrypted1.copyOf()
        tamperedCipher[tamperedCipher.lastIndex] = (tamperedCipher[tamperedCipher.lastIndex].toInt() xor 0x01).toByte()
        var tamperedFailed = false
        try {
            AesGcmEnvelope.decrypt(tamperedCipher, passphrase, iterations = 5_000)
        } catch (_: AEADBadTagException) {
            tamperedFailed = true
        }
        assertTrue("Tampered ciphertext must fail AEAD authentication", tamperedFailed)

        // Flipping 1 bit in authenticated header (salt/IV) must fail AAD check.
        val tamperedHeader = encrypted1.copyOf()
        tamperedHeader[10] = (tamperedHeader[10].toInt() xor 0xFF).toByte()
        var headerFailed = false
        try {
            AesGcmEnvelope.decrypt(tamperedHeader, passphrase, iterations = 5_000)
        } catch (_: AEADBadTagException) {
            headerFailed = true
        }
        assertTrue("Tampered header/salt must fail AAD verification", headerFailed)
    }

    @Test
    fun generatesValidWebDavBasicAuthAndS3SigV4Headers() {
        val basic = WebDavSyncDestination.buildBasicAuthHeader("brian", "s3cr3t")
        assertEquals("Basic YnJpYW46czNjcjN0", basic)

        val headers = S3CompatibleSyncDestination.signPutRequest(
            host = "example.r2.cloudflarestorage.com",
            canonicalUri = "/vault-bucket/aim-recorder/memo.m4a.aimenc",
            payload = "test-bytes".toByteArray(),
            region = "auto",
            accessKeyId = "AKIAEXAMPLE",
            secretAccessKey = "secret-key-example",
            epochMs = 1798470000000L
        )
        assertTrue(headers["Authorization"]!!.startsWith("AWS4-HMAC-SHA256 Credential=AKIAEXAMPLE/20261228/auto/s3/aws4_request"))
        assertTrue(headers["Authorization"]!!.contains("SignedHeaders=host;x-amz-content-sha256;x-amz-date"))
        assertEquals(64, headers["x-amz-content-sha256"]!!.length)
    }
}
