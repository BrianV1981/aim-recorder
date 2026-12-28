package com.aim.recorder.security

import com.aim.recorder.storage.SidecarStorageContract
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class SyncDestinationType(val key: String, val label: String) {
    NONE("none", "Disabled"),
    WEBDAV("webdav", "WebDAV"),
    S3_COMPATIBLE("s3", "S3-Compatible");

    companion object {
        fun fromKey(key: String?): SyncDestinationType {
            return entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: NONE
        }
    }
}

data class SyncUploadResult(
    val success: Boolean,
    val uploadedCount: Int,
    val encrypted: Boolean,
    val message: String
)

/**
 * Pluggable standalone export interface enabling open-source users to ship recordings
 * directly to their own WebDAV or S3-Compatible storage (with optional client-side
 * AES-256-GCM encryption) with zero lock-in to aim-mobile-backup or Google Play Services.
 */
interface SyncDestination {
    val type: SyncDestinationType
    val displayName: String

    fun uploadRecording(
        audioFile: File,
        sidecarFile: File?,
        mediaFiles: List<File> = emptyList(),
        encryptPassphrase: String? = null
    ): SyncUploadResult
}

/**
 * Standalone WebDAV (Nextcloud, OwnCloud, Synology, Apache/Nginx DAV) exporter over pure HttpURLConnection.
 */
class WebDavSyncDestination(
    private val baseUrl: String,
    private val username: String,
    private val password: String
) : SyncDestination {

    override val type: SyncDestinationType = SyncDestinationType.WEBDAV
    override val displayName: String = "WebDAV"

    override fun uploadRecording(
        audioFile: File,
        sidecarFile: File?,
        mediaFiles: List<File>,
        encryptPassphrase: String?
    ): SyncUploadResult {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (!cleanBase.startsWith("http://") && !cleanBase.startsWith("https://")) {
            return SyncUploadResult(false, 0, false, "WebDAV URL must start with http:// or https://")
        }
        val encrypt = !encryptPassphrase.isNullOrBlank()
        val authHeader = buildBasicAuthHeader(username, password)

        val targets = buildList {
            add(audioFile to audioFile.name)
            if (sidecarFile != null && sidecarFile.exists()) {
                add(sidecarFile to ".props/${sidecarFile.name}")
            }
            mediaFiles.filter { it.exists() }.forEach { media ->
                add(media to ".props/media/${media.name}")
            }
        }

        var uploaded = 0
        for ((file, relPath) in targets) {
            val remotePath = if (encrypt) "$relPath.aimenc" else relPath
            val payload = if (encrypt) {
                AesGcmEnvelope.encrypt(file.readBytes(), encryptPassphrase)
            } else {
                file.readBytes()
            }
            val url = URI("$cleanBase/$remotePath").toURL()
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Authorization", authHeader)
                setRequestProperty("Content-Type", if (encrypt) "application/octet-stream" else guessContentType(file.name))
                setFixedLengthStreamingMode(payload.size)
            }
            try {
                conn.outputStream.use { it.write(payload) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    return SyncUploadResult(false, uploaded, encrypt, "WebDAV PUT failed ($code) on $remotePath")
                }
                uploaded++
            } finally {
                conn.disconnect()
            }
        }
        return SyncUploadResult(true, uploaded, encrypt, "Uploaded $uploaded file(s) to WebDAV${if (encrypt) " (AES-256-GCM)" else ""}")
    }

    companion object {
        private const val BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

        internal fun buildBasicAuthHeader(user: String, pass: String): String {
            val encoded = encodeBase64("$user:$pass".toByteArray(StandardCharsets.UTF_8))
            return "Basic $encoded"
        }

        internal fun encodeBase64(bytes: ByteArray): String {
            val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
            var i = 0
            while (i < bytes.size) {
                val b0 = bytes[i].toInt() and 0xFF
                val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xFF else 0
                val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xFF else 0
                val triple = (b0 shl 16) or (b1 shl 8) or b2
                sb.append(BASE64_ALPHABET[(triple ushr 18) and 0x3F])
                sb.append(BASE64_ALPHABET[(triple ushr 12) and 0x3F])
                sb.append(if (i + 1 < bytes.size) BASE64_ALPHABET[(triple ushr 6) and 0x3F] else '=')
                sb.append(if (i + 2 < bytes.size) BASE64_ALPHABET[triple and 0x3F] else '=')
                i += 3
            }
            return sb.toString()
        }

        internal fun guessContentType(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
            "m4a" -> "audio/mp4"
            "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"
            "json" -> "application/json"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "application/octet-stream"
        }
    }
}

/**
 * Pure-JVM AWS Signature Version 4 (SigV4) S3-compatible exporter (Cloudflare R2, MinIO,
 * Backblaze B2 S3, Wasabi, AWS S3) over pure HttpURLConnection — zero AWS SDK bloat.
 */
class S3CompatibleSyncDestination(
    private val endpointUrl: String,
    private val bucket: String,
    private val region: String = "auto",
    private val accessKeyId: String,
    private val secretAccessKey: String,
    private val keyPrefix: String = "aim-recorder"
) : SyncDestination {

    override val type: SyncDestinationType = SyncDestinationType.S3_COMPATIBLE
    override val displayName: String = "S3-Compatible"

    override fun uploadRecording(
        audioFile: File,
        sidecarFile: File?,
        mediaFiles: List<File>,
        encryptPassphrase: String?
    ): SyncUploadResult {
        val cleanEndpoint = endpointUrl.trim().trimEnd('/')
        val cleanBucket = bucket.trim().trim('/')
        if (!cleanEndpoint.startsWith("http://") && !cleanEndpoint.startsWith("https://")) {
            return SyncUploadResult(false, 0, false, "S3 endpoint URL must start with http:// or https://")
        }
        if (cleanBucket.isEmpty() || accessKeyId.isBlank() || secretAccessKey.isBlank()) {
            return SyncUploadResult(false, 0, false, "S3 bucket, access key, and secret key are required")
        }

        val encrypt = !encryptPassphrase.isNullOrBlank()
        val prefix = keyPrefix.trim().trim('/')

        val targets = buildList {
            add(audioFile to audioFile.name)
            if (sidecarFile != null && sidecarFile.exists()) {
                add(sidecarFile to ".props/${sidecarFile.name}")
            }
            mediaFiles.filter { it.exists() }.forEach { media ->
                add(media to ".props/media/${media.name}")
            }
        }

        var uploaded = 0
        for ((file, relPath) in targets) {
            val objectName = if (encrypt) "$relPath.aimenc" else relPath
            val fullObjectPath = if (prefix.isNotEmpty()) "/$cleanBucket/$prefix/$objectName" else "/$cleanBucket/$objectName"
            val payload = if (encrypt) {
                AesGcmEnvelope.encrypt(file.readBytes(), encryptPassphrase)
            } else {
                file.readBytes()
            }

            val uri = URI("$cleanEndpoint$fullObjectPath")
            val host = if (uri.port > 0) "${uri.host}:${uri.port}" else uri.host
            val signedHeaders = signPutRequest(
                host = host,
                canonicalUri = uri.rawPath,
                payload = payload,
                region = region.ifBlank { "us-east-1" },
                accessKeyId = accessKeyId,
                secretAccessKey = secretAccessKey
            )

            val conn = (uri.toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 30_000
                signedHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                setRequestProperty("Content-Type", if (encrypt) "application/octet-stream" else WebDavSyncDestination.guessContentType(file.name))
                setFixedLengthStreamingMode(payload.size)
            }
            try {
                conn.outputStream.use { it.write(payload) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    return SyncUploadResult(false, uploaded, encrypt, "S3 PUT failed ($code) on $objectName")
                }
                uploaded++
            } finally {
                conn.disconnect()
            }
        }
        return SyncUploadResult(true, uploaded, encrypt, "Uploaded $uploaded file(s) to S3${if (encrypt) " (AES-256-GCM)" else ""}")
    }

    companion object {
        internal fun signPutRequest(
            host: String,
            canonicalUri: String,
            payload: ByteArray,
            region: String,
            accessKeyId: String,
            secretAccessKey: String,
            epochMs: Long = System.currentTimeMillis()
        ): Map<String, String> {
            val amzDate = formatUtc(epochMs, "yyyyMMdd'T'HHmmss'Z'")
            val dateStamp = formatUtc(epochMs, "yyyyMMdd")
            val payloadHash = SidecarStorageContract.computeSha256Hex(payload)

            val canonicalHeaders = "host:$host\nx-amz-content-sha256:$payloadHash\nx-amz-date:$amzDate\n"
            val signedHeaders = "host;x-amz-content-sha256;x-amz-date"
            val canonicalRequest = "PUT\n$canonicalUri\n\n$canonicalHeaders\n$signedHeaders\n$payloadHash"
            val canonicalReqHash = SidecarStorageContract.computeSha256Hex(
                canonicalRequest.toByteArray(StandardCharsets.UTF_8)
            )

            val credentialScope = "$dateStamp/$region/s3/aws4_request"
            val stringToSign = "AWS4-HMAC-SHA256\n$amzDate\n$credentialScope\n$canonicalReqHash"

            val kDate = hmacSha256("AWS4$secretAccessKey".toByteArray(StandardCharsets.UTF_8), dateStamp)
            val kRegion = hmacSha256(kDate, region)
            val kService = hmacSha256(kRegion, "s3")
            val kSigning = hmacSha256(kService, "aws4_request")
            val signature = hmacSha256(kSigning, stringToSign).joinToString("") { "%02x".format(Locale.US, it) }

            val authorization = "AWS4-HMAC-SHA256 Credential=$accessKeyId/$credentialScope, SignedHeaders=$signedHeaders, Signature=$signature"
            return mapOf(
                "Host" to host,
                "x-amz-content-sha256" to payloadHash,
                "x-amz-date" to amzDate,
                "Authorization" to authorization
            )
        }

        private fun hmacSha256(key: ByteArray, data: String): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            return mac.doFinal(data.toByteArray(StandardCharsets.UTF_8))
        }

        private fun formatUtc(epochMs: Long, pattern: String): String {
            return SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(epochMs))
        }
    }
}
