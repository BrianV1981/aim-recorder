package com.aim.recorder.security

import com.aim.recorder.storage.SidecarStorageContract
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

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
 * Pure-JVM RFC 3986 path-segment encoder & URI builder for WebDAV and AWS SigV4 S3 targets.
 *
 * Encodes every byte outside RFC 3986 unreserved characters (`A-Z`, `a-z`, `0-9`, `-`, `.`, `_`, `~`)
 * as uppercase `%XX` — including `+` (`%2B`) and spaces (`%20`) — so E.164 phone filenames
 * (`phone_..._+18135551212.m4a`) and spaced Nextcloud folders never trigger `URISyntaxException`
 * or AWS SigV4 `SignatureDoesNotMatch`.
 */
internal object SyncUriCodec {

    fun encodeSegment(raw: String): String {
        val bytes = raw.toByteArray(StandardCharsets.UTF_8)
        val sb = StringBuilder(bytes.size + 16)
        for (b in bytes) {
            val ch = b.toInt() and 0xFF
            val isUnreserved = (ch in 'A'.code..'Z'.code) ||
                (ch in 'a'.code..'z'.code) ||
                (ch in '0'.code..'9'.code) ||
                ch == '-'.code ||
                ch == '.'.code ||
                ch == '_'.code ||
                ch == '~'.code
            if (isUnreserved) {
                sb.append(ch.toChar())
            } else {
                sb.append(String.format(Locale.US, "%%%02X", ch))
            }
        }
        return sb.toString()
    }

    fun decodePercentSegment(encoded: String): String {
        val out = ByteArrayOutputStream(encoded.length)
        var i = 0
        while (i < encoded.length) {
            val c = encoded[i]
            if (c == '%' && i + 2 < encoded.length) {
                val hi = Character.digit(encoded[i + 1], 16)
                val lo = Character.digit(encoded[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            val utf8 = c.toString().toByteArray(StandardCharsets.UTF_8)
            out.write(utf8, 0, utf8.size)
            i++
        }
        return String(out.toByteArray(), StandardCharsets.UTF_8)
    }

    fun decodePercentPath(rawPath: String): String {
        return rawPath.split('/')
            .joinToString("/") { seg -> if (seg.isEmpty()) "" else decodePercentSegment(seg) }
    }

    /**
     * Parses [baseUrl] (`http://` or `https://` with optional path that may contain unencoded spaces)
     * and appends raw (unencoded) [relativePath] segments encoded per RFC 3986.
     */
    fun buildEndpointUri(
        baseUrl: String,
        relativePath: String = "",
        trailingSlash: Boolean = false
    ): URI {
        val trimmed = baseUrl.trim()
        val schemeSep = trimmed.indexOf("://")
        require(schemeSep > 0) { "URL must start with http:// or https://" }
        val scheme = trimmed.substring(0, schemeSep).lowercase(Locale.US)
        require(scheme == "http" || scheme == "https") { "Unsupported URL scheme: $scheme" }

        val rest = trimmed.substring(schemeSep + 3)
        val firstSlash = rest.indexOf('/')
        val authority = if (firstSlash >= 0) rest.substring(0, firstSlash) else rest
        require(authority.isNotBlank()) { "URL host is missing" }
        val rawBasePath = if (firstSlash >= 0) rest.substring(firstSlash) else ""

        val baseSegments = rawBasePath.split('/')
            .filter { it.isNotEmpty() }
            .map { encodeSegment(decodePercentSegment(it)) }

        val relSegments = relativePath.split('/')
            .filter { it.isNotEmpty() }
            .map { encodeSegment(it) }

        val allSegments = baseSegments + relSegments
        val joinedPath = if (allSegments.isEmpty()) {
            "/"
        } else {
            "/" + allSegments.joinToString("/") + if (trailingSlash) "/" else ""
        }
        return URI("$scheme://$authority$joinedPath")
    }
}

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
        encryptPassphrase: String? = null,
        requireEncryption: Boolean = false
    ): SyncUploadResult

    fun testConnection(): SyncUploadResult
}

/**
 * Standalone WebDAV (Nextcloud, OwnCloud, Synology, Apache/Nginx DAV) exporter over pure JVM sockets & HttpURLConnection.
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
        encryptPassphrase: String?,
        requireEncryption: Boolean
    ): SyncUploadResult {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (!cleanBase.startsWith("http://") && !cleanBase.startsWith("https://")) {
            return SyncUploadResult(false, 0, false, "WebDAV URL must start with http:// or https://")
        }
        if (requireEncryption && encryptPassphrase.isNullOrBlank()) {
            return SyncUploadResult(false, 0, false, StandaloneSyncCoordinator.FAIL_CLOSED_BLANK_PASSPHRASE_MSG)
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

        // RFC 4918: Ensure required parent collections (.props and .props/media) exist before PUT
        // so Nextcloud/OwnCloud/Apache/Synology never reject sidecar or photo uploads with 409 Conflict.
        val requiredCollections = LinkedHashSet<String>()
        for ((_, relPath) in targets) {
            val slashIdx = relPath.indexOf('/')
            if (slashIdx > 0) {
                var idx = slashIdx
                while (idx > 0) {
                    requiredCollections.add(relPath.substring(0, idx))
                    idx = relPath.indexOf('/', idx + 1)
                }
            }
        }
        for (colRel in requiredCollections) {
            val mkcolErr = ensureWebDavCollection(cleanBase, colRel, authHeader)
            if (mkcolErr != null) {
                return SyncUploadResult(false, 0, encrypt, mkcolErr)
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
            val code = putPayload(cleanBase, remotePath, payload, authHeader, encrypt, file.name)
            if (code == 409 && !remotePath.contains('/')) {
                // Root subfolder did not exist yet -> create base collection once and retry PUT.
                val baseCode = sendWebDavMkcol(SyncUriCodec.buildEndpointUri(cleanBase, "", trailingSlash = true), authHeader)
                if (baseCode in ACCEPTED_MKCOL_CODES) {
                    val retryCode = putPayload(cleanBase, remotePath, payload, authHeader, encrypt, file.name)
                    if (retryCode in 200..299) {
                        uploaded++
                        continue
                    }
                    return SyncUploadResult(false, uploaded, encrypt, "WebDAV PUT failed ($retryCode) on $remotePath")
                }
            }
            if (code !in 200..299) {
                return SyncUploadResult(false, uploaded, encrypt, "WebDAV PUT failed ($code) on $remotePath")
            }
            uploaded++
        }
        return SyncUploadResult(true, uploaded, encrypt, "Uploaded $uploaded file(s) to WebDAV${if (encrypt) " (AES-256-GCM)" else ""}")
    }

    override fun testConnection(): SyncUploadResult {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (!cleanBase.startsWith("http://") && !cleanBase.startsWith("https://")) {
            return SyncUploadResult(false, 0, false, "WebDAV URL must start with http:// or https://")
        }
        val authHeader = buildBasicAuthHeader(username, password)
        val mkcolErr = ensureWebDavCollection(cleanBase, SidecarStorageContract.PROPS_DIR_NAME, authHeader)
        return if (mkcolErr == null) {
            SyncUploadResult(true, 0, false, "WebDAV connected (.props collection ready)")
        } else {
            SyncUploadResult(false, 0, false, mkcolErr)
        }
    }

    private fun putPayload(
        cleanBase: String,
        remotePath: String,
        payload: ByteArray,
        authHeader: String,
        encrypt: Boolean,
        originalFileName: String
    ): Int {
        val uri = SyncUriCodec.buildEndpointUri(cleanBase, remotePath, trailingSlash = false)
        val conn = (uri.toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Authorization", authHeader)
            setRequestProperty("Content-Type", if (encrypt) "application/octet-stream" else guessContentType(originalFileName))
            setFixedLengthStreamingMode(payload.size)
        }
        return try {
            conn.outputStream.use { it.write(payload) }
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    private fun ensureWebDavCollection(
        cleanBase: String,
        relativeCollection: String,
        authHeader: String
    ): String? {
        val colUri = SyncUriCodec.buildEndpointUri(cleanBase, relativeCollection, trailingSlash = true)
        var code = sendWebDavMkcol(colUri, authHeader)
        if (code == 409 && !relativeCollection.contains('/')) {
            // Base folder itself may not exist yet -> MKCOL base folder once and retry.
            val baseUri = SyncUriCodec.buildEndpointUri(cleanBase, "", trailingSlash = true)
            val baseCode = sendWebDavMkcol(baseUri, authHeader)
            if (baseCode in ACCEPTED_MKCOL_CODES) {
                code = sendWebDavMkcol(colUri, authHeader)
            }
        }
        return if (code in ACCEPTED_MKCOL_CODES) {
            null
        } else {
            "WebDAV MKCOL failed ($code) on $relativeCollection/"
        }
    }

    companion object {
        private const val BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        private val ACCEPTED_MKCOL_CODES = setOf(200, 201, 204, 301, 302, 405)

        /**
         * Sends an RFC 4918 `MKCOL` request over raw Socket / SSLSocket because both OpenJDK and
         * Android's internal HttpURLConnection implementation reject `"MKCOL"` with ProtocolException.
         */
        internal fun sendWebDavMkcol(collectionUri: URI, authHeader: String): Int {
            val scheme = collectionUri.scheme.lowercase(Locale.US)
            val host = collectionUri.host ?: throw IllegalArgumentException("Missing WebDAV host")
            val port = if (collectionUri.port > 0) {
                collectionUri.port
            } else if (scheme == "https") {
                443
            } else {
                80
            }
            val rawPath = collectionUri.rawPath.ifEmpty { "/" }.let { if (it.endsWith("/")) it else "$it/" }
            val hostHeader = if (collectionUri.port > 0) "$host:${collectionUri.port}" else host

            val tcp = Socket()
            tcp.connect(InetSocketAddress(host, port), 15_000)
            tcp.soTimeout = 30_000

            val activeSocket: Socket = if (scheme == "https") {
                val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
                (sslFactory.createSocket(tcp, host, port, true) as SSLSocket).apply {
                    sslParameters = sslParameters.apply {
                        endpointIdentificationAlgorithm = "HTTPS"
                    }
                    startHandshake()
                }
            } else {
                tcp
            }

            activeSocket.use { sock ->
                val req = buildString {
                    append("MKCOL ").append(rawPath).append(" HTTP/1.1\r\n")
                    append("Host: ").append(hostHeader).append("\r\n")
                    append("Authorization: ").append(authHeader).append("\r\n")
                    append("User-Agent: AIMRecorder/1.1.1\r\n")
                    append("Content-Length: 0\r\n")
                    append("Connection: close\r\n\r\n")
                }
                val out = sock.getOutputStream()
                out.write(req.toByteArray(StandardCharsets.ISO_8859_1))
                out.flush()

                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.ISO_8859_1))
                val statusLine = reader.readLine() ?: return -1
                val parts = statusLine.trim().split(Regex("\\s+"))
                return if (parts.size >= 2) parts[1].toIntOrNull() ?: -1 else -1
            }
        }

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
        encryptPassphrase: String?,
        requireEncryption: Boolean
    ): SyncUploadResult {
        val cleanEndpoint = endpointUrl.trim().trimEnd('/')
        val cleanBucket = bucket.trim().trim('/')
        if (!cleanEndpoint.startsWith("http://") && !cleanEndpoint.startsWith("https://")) {
            return SyncUploadResult(false, 0, false, "S3 endpoint URL must start with http:// or https://")
        }
        if (cleanBucket.isEmpty() || accessKeyId.isBlank() || secretAccessKey.isBlank()) {
            return SyncUploadResult(false, 0, false, "S3 bucket, access key, and secret key are required")
        }
        if (requireEncryption && encryptPassphrase.isNullOrBlank()) {
            return SyncUploadResult(false, 0, false, StandaloneSyncCoordinator.FAIL_CLOSED_BLANK_PASSPHRASE_MSG)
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
            val fullRelative = if (prefix.isNotEmpty()) {
                "$cleanBucket/$prefix/$objectName"
            } else {
                "$cleanBucket/$objectName"
            }
            val payload = if (encrypt) {
                AesGcmEnvelope.encrypt(file.readBytes(), encryptPassphrase)
            } else {
                file.readBytes()
            }

            val uri = SyncUriCodec.buildEndpointUri(cleanEndpoint, fullRelative, trailingSlash = false)
            val host = if (uri.port > 0) "${uri.host}:${uri.port}" else uri.host
            val signedHeaders = signRequest(
                method = "PUT",
                host = host,
                canonicalUri = uri.rawPath,
                payload = payload,
                region = region.ifBlank { "us-east-1" },
                accessKeyId = accessKeyId.trim(),
                secretAccessKey = secretAccessKey.trim()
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

    override fun testConnection(): SyncUploadResult {
        val cleanEndpoint = endpointUrl.trim().trimEnd('/')
        val cleanBucket = bucket.trim().trim('/')
        if (!cleanEndpoint.startsWith("http://") && !cleanEndpoint.startsWith("https://")) {
            return SyncUploadResult(false, 0, false, "S3 endpoint URL must start with http:// or https://")
        }
        if (cleanBucket.isEmpty() || accessKeyId.isBlank() || secretAccessKey.isBlank()) {
            return SyncUploadResult(false, 0, false, "S3 bucket, access key, and secret key are required")
        }
        val prefix = keyPrefix.trim().trim('/')
        val probeRelative = if (prefix.isNotEmpty()) {
            "$cleanBucket/$prefix/.aim-sync-probe"
        } else {
            "$cleanBucket/.aim-sync-probe"
        }
        val uri = SyncUriCodec.buildEndpointUri(cleanEndpoint, probeRelative, trailingSlash = false)
        val host = if (uri.port > 0) "${uri.host}:${uri.port}" else uri.host
        val signedHeaders = signRequest(
            method = "HEAD",
            host = host,
            canonicalUri = uri.rawPath,
            payload = ByteArray(0),
            region = region.ifBlank { "us-east-1" },
            accessKeyId = accessKeyId.trim(),
            secretAccessKey = secretAccessKey.trim()
        )
        val conn = (uri.toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            connectTimeout = 15_000
            readTimeout = 20_000
            signedHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            val code = conn.responseCode
            if (code in 200..299 || code == 404) {
                SyncUploadResult(true, 0, false, "S3 connected (bucket '$cleanBucket' & SigV4 verified)")
            } else {
                SyncUploadResult(false, 0, false, "S3 HEAD check failed ($code) on bucket '$cleanBucket'")
            }
        } finally {
            conn.disconnect()
        }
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
        ): Map<String, String> = signRequest(
            method = "PUT",
            host = host,
            canonicalUri = canonicalUri,
            payload = payload,
            region = region,
            accessKeyId = accessKeyId,
            secretAccessKey = secretAccessKey,
            epochMs = epochMs
        )

        internal fun signRequest(
            method: String,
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
            val canonicalRequest = "$method\n$canonicalUri\n\n$canonicalHeaders\n$signedHeaders\n$payloadHash"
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
