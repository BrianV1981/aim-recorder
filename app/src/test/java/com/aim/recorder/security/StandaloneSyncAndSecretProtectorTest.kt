package com.aim.recorder.security

import com.aim.recorder.capture.RecordingStateBus
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.storage.RecordingBookmark
import com.aim.recorder.storage.RecordingSettingsStore
import com.aim.recorder.storage.SidecarMetadataV2
import com.aim.recorder.storage.SidecarStorageContract
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator

class StandaloneSyncAndSecretProtectorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private var server: HttpServer? = null

    @Before
    fun setUp() {
        RecordingStateBus.resetForTest()
    }

    @After
    fun tearDown() {
        server?.stop(0)
        server = null
        RecordingStateBus.resetForTest()
    }

    @Test
    fun secretProtectorEncryptsAtRestRejectsTamperingAndMigratesLegacyPlaintextJson() {
        val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
        val testKey = keyGen.generateKey()
        val protector = AesGcmSecretProtector { testKey }

        val sealed1 = protector.protect("r2-super-secret-key")
        val sealed2 = protector.protect("r2-super-secret-key")
        assertTrue(SecretProtector.isProtectedValue(sealed1))
        assertNotEquals("Randomized IV must produce distinct ciphertexts", sealed1, sealed2)
        assertFalse(sealed1.contains("r2-super-secret-key"))
        assertEquals("r2-super-secret-key", protector.unprotect(sealed1))
        assertEquals("", protector.protect(""))
        assertEquals("", protector.unprotect(""))

        // Tampering with aimks1 ciphertext must fail GCM tag authentication.
        val corrupted = sealed1.dropLast(2) + if (sealed1.endsWith("AA")) "BB" else "AA"
        var tamperRejected = false
        try {
            protector.unprotect(corrupted)
        } catch (_: Exception) {
            tamperRejected = true
        }
        assertTrue("Tampered aimks1 secret envelope must fail authentication", tamperRejected)

        // Write a simulated v1.1.0 legacy config file with raw plaintext secrets on disk.
        val configFile = File(tempFolder.root, RecordingSettingsStore.CONFIG_FILE_NAME)
        val plainStore = RecordingSettingsStore(configFile)
        plainStore.save(
            RecorderAppConfig(
                standaloneSyncType = "s3",
                standaloneSyncUrl = "https://example.r2.cloudflarestorage.com",
                standaloneSyncUsername = "AKIAIOSFODNN7EXAMPLE",
                standaloneSyncSecret = "legacy-plaintext-secret-key",
                standaloneSyncPassphrase = "legacy-plaintext-passphrase"
            )
        )
        assertTrue(configFile.readText().contains("legacy-plaintext-secret-key"))
        assertTrue(configFile.readText().contains("legacy-plaintext-passphrase"))

        // Opening with AesGcmSecretProtector must unseal cleanly AND migrate the on-disk file to aimks1:.
        val protectedStore = RecordingSettingsStore(configFile, protector)
        val loaded = protectedStore.load()
        assertEquals("legacy-plaintext-secret-key", loaded.standaloneSyncSecret)
        assertEquals("legacy-plaintext-passphrase", loaded.standaloneSyncPassphrase)

        val migratedDiskJson = configFile.readText(StandardCharsets.UTF_8)
        assertFalse("Migrated JSON must not contain cleartext sync secret", migratedDiskJson.contains("legacy-plaintext-secret-key"))
        assertFalse("Migrated JSON must not contain cleartext passphrase", migratedDiskJson.contains("legacy-plaintext-passphrase"))
        assertTrue("Migrated JSON must contain aimks1: envelopes", migratedDiskJson.contains(SecretProtector.ENVELOPE_PREFIX))

        // Subsequent save + load round-trips cleanly without double-wrapping.
        protectedStore.save(loaded.copy(standaloneSyncSecret = "rotated-secret-v2"))
        val reloaded = protectedStore.load()
        assertEquals("rotated-secret-v2", reloaded.standaloneSyncSecret)
        assertEquals("legacy-plaintext-passphrase", reloaded.standaloneSyncPassphrase)
    }

    @Test
    fun failsClosedWhenEncryptionEnabledWithBlankPassphraseAndNeverTouchesNetwork() {
        val requestCounter = AtomicInteger(0)
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                requestCounter.incrementAndGet()
                ex.sendResponseHeaders(200, -1)
                ex.close()
            }
            start()
        }
        server = srv
        val port = srv.address.port

        val audioFile = File(tempFolder.root, "memo_20261228-210000_test.m4a").apply {
            writeBytes("SENSITIVE_AUDIO_BYTES".toByteArray(StandardCharsets.UTF_8))
        }
        val sha = SidecarStorageContract.computeSha256Hex(audioFile)
        val meta = SidecarMetadataV2(
            sourceType = "voice_memo",
            direction = "memo",
            startedAtIso = "2026-12-28T21:00:00Z",
            durationMs = 5_000L,
            sha256 = sha
        )
        val sidecar = SidecarStorageContract.sidecarFileForAudio(audioFile)
        SidecarStorageContract.writeSidecarAtomically(sidecar, meta)

        val badConfig = RecorderAppConfig(
            standaloneSyncType = "webdav",
            standaloneSyncUrl = "http://127.0.0.1:$port/dav",
            standaloneSyncUsername = "brian",
            standaloneSyncSecret = "token",
            standaloneSyncEncryptEnabled = true,
            standaloneSyncPassphrase = "   "
        )

        val syncRes = StandaloneSyncCoordinator.executeSync(badConfig, audioFile, sidecar, meta)
        assertNotNull(syncRes)
        assertFalse("Blank passphrase with encryption ON must fail closed", syncRes!!.success)
        assertEquals(0, syncRes.uploadedCount)
        assertEquals("Zero network packets may be sent on fail-closed block", 0, requestCounter.get())
        assertEquals(StandaloneSyncCoordinator.FAIL_CLOSED_BLANK_PASSPHRASE_MSG, RecordingStateBus.state.value.lastStandaloneSyncError)

        val testConnRes = StandaloneSyncCoordinator.testConnection(badConfig)
        assertFalse(testConnRes.success)
        assertEquals(0, requestCounter.get())

        // Direct destination invocation with requireEncryption=true must also fail closed.
        val directRes = WebDavSyncDestination("http://127.0.0.1:$port/dav", "brian", "token")
            .uploadRecording(audioFile, sidecar, emptyList(), encryptPassphrase = "", requireEncryption = true)
        assertFalse(directRes.success)
        assertEquals(0, requestCounter.get())
    }

    @Test
    fun webDavIssuesMkcolForMissingCollectionsEscapesPlusAndSpacesAndUploadsEncryptedPayloads() {
        val collections = Collections.synchronizedSet(mutableSetOf("/dav", "/dav/AIM Space"))
        val storedObjects = ConcurrentHashMap<String, ByteArray>()
        val methodLog = Collections.synchronizedList(mutableListOf<String>())

        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val method = ex.requestMethod.uppercase()
                val rawPath = ex.requestURI.rawPath
                val decodedPath = SyncUriCodec.decodePercentPath(rawPath).trimEnd('/')
                methodLog.add("$method $rawPath")

                val auth = ex.requestHeaders.getFirst("Authorization")
                if (auth != WebDavSyncDestination.buildBasicAuthHeader("brian", "dav-pass")) {
                    ex.sendResponseHeaders(401, -1)
                    ex.close()
                    return@createContext
                }

                when (method) {
                    "MKCOL" -> {
                        val parent = decodedPath.substringBeforeLast('/', "")
                        if (parent.isNotEmpty() && parent !in collections) {
                            ex.sendResponseHeaders(409, -1)
                        } else if (!collections.add(decodedPath)) {
                            // RFC 4918: existing collection returns 405 Method Not Allowed
                            ex.sendResponseHeaders(405, -1)
                        } else {
                            ex.sendResponseHeaders(201, -1)
                        }
                        ex.close()
                    }

                    "PUT" -> {
                        val parent = decodedPath.substringBeforeLast('/', "")
                        if (parent !in collections) {
                            // Strict Nextcloud/Apache WebDAV 409 Conflict when parent collection was not MKCOL'd!
                            ex.sendResponseHeaders(409, -1)
                            ex.close()
                            return@createContext
                        }
                        val body = ex.requestBody.readBytes()
                        storedObjects[rawPath] = body
                        ex.sendResponseHeaders(201, -1)
                        ex.close()
                    }

                    else -> {
                        ex.sendResponseHeaders(405, -1)
                        ex.close()
                    }
                }
            }
            start()
        }
        server = srv
        val port = srv.address.port

        // Filename with '+' (cellular E.164 number) AND space, inside a base URL containing a space!
        val audioBytes = "CELLULAR_CALL_PCM_AAC_PAYLOAD".toByteArray(StandardCharsets.UTF_8)
        val photoBytes = "JPEG_JOBSITE_EVIDENCE".toByteArray(StandardCharsets.UTF_8)
        val audioFile = File(tempFolder.root, "phone_20261228-210000_+18135551212 call.m4a").apply {
            writeBytes(audioBytes)
        }
        val mediaFile = SidecarStorageContract.bookmarkMediaFileForAudio(audioFile, 1_500L, "jpg").apply {
            parentFile?.mkdirs()
            writeBytes(photoBytes)
        }
        val relAttachment = SidecarStorageContract.relativeAttachmentPath(audioFile, mediaFile)
        val sha = SidecarStorageContract.computeSha256Hex(audioFile)
        val meta = SidecarMetadataV2(
            schemaVersion = SidecarMetadataV2.SCHEMA_VERSION_V2_1,
            sourceType = "cellular",
            direction = "incoming",
            phoneNumber = "+18135551212",
            startedAtIso = "2026-12-28T21:00:00Z",
            durationMs = 12_000L,
            sha256 = sha,
            bookmarks = listOf(RecordingBookmark(offsetMs = 1_500L, label = "Evidence", attachment = relAttachment))
        )
        val sidecarFile = SidecarStorageContract.sidecarFileForAudio(audioFile)
        SidecarStorageContract.writeSidecarAtomically(sidecarFile, meta)

        val config = RecorderAppConfig(
            standaloneSyncType = "webdav",
            standaloneSyncUrl = "http://127.0.0.1:$port/dav/AIM Space/SubVault",
            standaloneSyncUsername = "brian",
            standaloneSyncSecret = "dav-pass",
            standaloneSyncEncryptEnabled = true,
            standaloneSyncPassphrase = "vault-sync-passphrase"
        )

        // 1. Test connection first (creates SubVault + .props via MKCOL).
        val testRes = StandaloneSyncCoordinator.testConnection(config)
        assertTrue("testConnection failed: ${testRes.message}", testRes.success)

        // 2. Execute full encrypted sync (audio + .props sidecar + .props/media photo).
        val uploadRes = StandaloneSyncCoordinator.executeSync(config, audioFile, sidecarFile, meta)
        assertNotNull(uploadRes)
        assertTrue("WebDAV upload failed: ${uploadRes!!.message}", uploadRes.success)
        assertEquals(3, uploadRes.uploadedCount)
        assertTrue(uploadRes.encrypted)
        assertNull(RecordingStateBus.state.value.lastStandaloneSyncError)
        assertTrue(RecordingStateBus.state.value.lastStandaloneSyncSummary!!.contains("WebDAV"))

        // 3. Re-run upload to verify 405 Method Not Allowed on already-created MKCOL collections succeeds cleanly.
        val secondRes = StandaloneSyncCoordinator.executeSync(config, audioFile, sidecarFile, meta)
        assertTrue("Idempotent re-upload failed: ${secondRes!!.message}", secondRes.success)

        // 4. Verify RFC 3986 '%2B' and '%20' path encoding and decrypt stored .aimenc payload bit-for-bit.
        val expectedAudioRawPath =
            "/dav/AIM%20Space/SubVault/phone_20261228-210000_%2B18135551212%20call.m4a.aimenc"
        val uploadedCipher = storedObjects[expectedAudioRawPath]
        assertNotNull("Expected RFC 3986 encoded path $expectedAudioRawPath in ${storedObjects.keys}", uploadedCipher)
        val decryptedAudio = AesGcmEnvelope.decrypt(uploadedCipher!!, "vault-sync-passphrase")
        assertArrayEquals(audioBytes, decryptedAudio)
    }

    @Test
    fun s3EscapesPlusInCanonicalUriVerifiesTestConnectionAndRespectsVaultPolicy() {
        val seenRequests = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val method = ex.requestMethod.uppercase()
                val rawPath = ex.requestURI.rawPath
                seenRequests.add(method to rawPath)
                val auth = ex.requestHeaders.getFirst("Authorization").orEmpty()
                if (!auth.startsWith("AWS4-HMAC-SHA256 Credential=AKIA_TEST/")) {
                    ex.sendResponseHeaders(403, -1)
                    ex.close()
                    return@createContext
                }
                if (method == "HEAD") {
                    // S3 returns 404 Not Found when credentials/signature are valid and probe key doesn't exist.
                    ex.sendResponseHeaders(404, -1)
                } else {
                    ex.requestBody.readBytes()
                    ex.sendResponseHeaders(200, -1)
                }
                ex.close()
            }
            start()
        }
        server = srv
        val port = srv.address.port

        val audioFile = File(tempFolder.root, "phone_20261228-210500_+18135559999.m4a").apply {
            writeBytes("S3_AUDIO".toByteArray(StandardCharsets.UTF_8))
        }
        val sha = SidecarStorageContract.computeSha256Hex(audioFile)
        val vaultMeta = SidecarMetadataV2(
            schemaVersion = SidecarMetadataV2.SCHEMA_VERSION_V2_1,
            sourceType = "cellular",
            direction = "incoming",
            phoneNumber = "+18135559999",
            startedAtIso = "2026-12-28T21:05:00Z",
            durationMs = 8_000L,
            sha256 = sha,
            vaultLocked = true
        )
        val sidecar = SidecarStorageContract.sidecarFileForAudio(audioFile)
        SidecarStorageContract.writeSidecarAtomically(sidecar, vaultMeta)

        val s3Config = RecorderAppConfig(
            standaloneSyncType = "s3",
            standaloneSyncUrl = "http://127.0.0.1:$port",
            standaloneSyncBucket = "sovereign-bucket",
            standaloneSyncRegion = "auto",
            standaloneSyncUsername = "AKIA_TEST",
            standaloneSyncSecret = "s3-secret-key",
            standaloneSyncEncryptEnabled = false,
            syncVaultRecordings = false
        )

        // Vault-locked recording must be suppressed when syncVaultRecordings == false.
        val suppressed = StandaloneSyncCoordinator.executeSync(s3Config, audioFile, sidecar, vaultMeta)
        assertNull(suppressed)
        assertEquals(0, seenRequests.size)

        // Test connection against S3 HEAD probe (404 -> valid signature & bucket reachability).
        val probe = StandaloneSyncCoordinator.testConnection(s3Config)
        assertTrue("S3 testConnection failed: ${probe.message}", probe.success)

        // Public recording must upload with '+' encoded as '%2B' in S3 path.
        val publicMeta = vaultMeta.copy(vaultLocked = false)
        val uploaded = StandaloneSyncCoordinator.executeSync(s3Config, audioFile, sidecar, publicMeta)
        assertNotNull(uploaded)
        assertTrue("S3 upload failed: ${uploaded!!.message}", uploaded.success)
        assertTrue(
            "Expected '%2B' encoded S3 PUT path, got $seenRequests",
            seenRequests.any { (m, p) -> m == "PUT" && p == "/sovereign-bucket/aim-recorder/phone_20261228-210500_%2B18135559999.m4a" }
        )
    }
}
