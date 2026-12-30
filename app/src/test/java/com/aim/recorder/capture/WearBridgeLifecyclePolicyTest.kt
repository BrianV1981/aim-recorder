package com.aim.recorder.capture

import com.aim.recorder.security.StandaloneSyncCoordinator
import com.aim.recorder.security.VaultFilterPolicy
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.storage.RecordingStorageManager
import com.aim.recorder.storage.SidecarStorageContract
import com.aim.recorder.storage.WearSidecarMerger
import com.aim.recorder.wear.protocol.WearBookmarkDto
import com.aim.recorder.wear.protocol.WearMemoManifest
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.Collections

class WearBridgeLifecyclePolicyTest {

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
    fun autoStartRequiresBothSettingEnabledAndBluetoothConnectPermission() {
        assertFalse(WearBridgeLifecyclePolicy.shouldAutoStartBridge(wearBridgeEnabled = false, hasBluetoothConnectPermission = false))
        assertFalse(WearBridgeLifecyclePolicy.shouldAutoStartBridge(wearBridgeEnabled = false, hasBluetoothConnectPermission = true))
        assertFalse(WearBridgeLifecyclePolicy.shouldAutoStartBridge(wearBridgeEnabled = true, hasBluetoothConnectPermission = false))
        assertTrue(WearBridgeLifecyclePolicy.shouldAutoStartBridge(wearBridgeEnabled = true, hasBluetoothConnectPermission = true))
    }

    @Test
    fun startupParksWhenBluetoothTemporarilyDisabledAndIsIdempotentWhenAlreadyListening() {
        // Disabled in config, missing permission, or no hardware -> STOP_SERVICE
        assertEquals(
            WearBridgeLifecycleAction.STOP_SERVICE,
            WearBridgeLifecyclePolicy.evaluateStartupOrEnsure(
                wearBridgeEnabled = false,
                hasBluetoothConnectPermission = true,
                hasBluetoothHardware = true,
                isAdapterEnabled = true,
                isListenerActive = false
            )
        )
        assertEquals(
            WearBridgeLifecycleAction.STOP_SERVICE,
            WearBridgeLifecyclePolicy.evaluateStartupOrEnsure(
                wearBridgeEnabled = true,
                hasBluetoothConnectPermission = false,
                hasBluetoothHardware = true,
                isAdapterEnabled = true,
                isListenerActive = false
            )
        )
        assertEquals(
            WearBridgeLifecycleAction.STOP_SERVICE,
            WearBridgeLifecyclePolicy.evaluateStartupOrEnsure(
                wearBridgeEnabled = true,
                hasBluetoothConnectPermission = true,
                hasBluetoothHardware = false,
                isAdapterEnabled = false,
                isListenerActive = false
            )
        )

        // Bluetooth currently OFF (e.g. Airplane mode at boot) -> park and wait for STATE_ON instead of killing service
        assertEquals(
            WearBridgeLifecycleAction.PARK_WAITING_FOR_BLUETOOTH,
            WearBridgeLifecyclePolicy.evaluateStartupOrEnsure(
                wearBridgeEnabled = true,
                hasBluetoothConnectPermission = true,
                hasBluetoothHardware = true,
                isAdapterEnabled = false,
                isListenerActive = false
            )
        )

        // Bluetooth ON and not listening yet -> open RFCOMM server socket
        assertEquals(
            WearBridgeLifecycleAction.OPEN_RFCOMM_LISTENER,
            WearBridgeLifecyclePolicy.evaluateStartupOrEnsure(
                wearBridgeEnabled = true,
                hasBluetoothConnectPermission = true,
                hasBluetoothHardware = true,
                isAdapterEnabled = true,
                isListenerActive = false
            )
        )

        // Bluetooth ON and already listening -> idempotent NO_OP
        assertEquals(
            WearBridgeLifecycleAction.NO_OP,
            WearBridgeLifecyclePolicy.evaluateStartupOrEnsure(
                wearBridgeEnabled = true,
                hasBluetoothConnectPermission = true,
                hasBluetoothHardware = true,
                isAdapterEnabled = true,
                isListenerActive = true
            )
        )
    }

    @Test
    fun recoversRfcommListenerAcrossBluetoothOffAndOnStateTransitions() {
        // Active listener + user turns Bluetooth OFF -> park listener without stopping service
        assertEquals(
            WearBridgeLifecycleAction.PARK_WAITING_FOR_BLUETOOTH,
            WearBridgeLifecyclePolicy.evaluateAdapterStateChange(
                wearBridgeEnabled = true,
                hasBluetoothConnectPermission = true,
                adapterState = WearBridgeLifecyclePolicy.BLUETOOTH_STATE_TURNING_OFF,
                isListenerActive = true
            )
        )
        assertEquals(
            WearBridgeLifecycleAction.PARK_WAITING_FOR_BLUETOOTH,
            WearBridgeLifecyclePolicy.evaluateAdapterStateChange(
                wearBridgeEnabled = true,
                hasBluetoothConnectPermission = true,
                adapterState = WearBridgeLifecyclePolicy.BLUETOOTH_STATE_OFF,
                isListenerActive = false
            )
        )

        // Intermediate TURNING_ON -> wait cleanly until STATE_ON
        assertEquals(
            WearBridgeLifecycleAction.NO_OP,
            WearBridgeLifecyclePolicy.evaluateAdapterStateChange(
                wearBridgeEnabled = true,
                hasBluetoothConnectPermission = true,
                adapterState = WearBridgeLifecyclePolicy.BLUETOOTH_STATE_TURNING_ON,
                isListenerActive = false
            )
        )

        // Bluetooth reaches STATE_ON -> automatically re-open RFCOMM listener
        assertEquals(
            WearBridgeLifecycleAction.OPEN_RFCOMM_LISTENER,
            WearBridgeLifecyclePolicy.evaluateAdapterStateChange(
                wearBridgeEnabled = true,
                hasBluetoothConnectPermission = true,
                adapterState = WearBridgeLifecyclePolicy.BLUETOOTH_STATE_ON,
                isListenerActive = false
            )
        )

        // Duplicate STATE_ON while already listening -> idempotent NO_OP
        assertEquals(
            WearBridgeLifecycleAction.NO_OP,
            WearBridgeLifecyclePolicy.evaluateAdapterStateChange(
                wearBridgeEnabled = true,
                hasBluetoothConnectPermission = true,
                adapterState = WearBridgeLifecyclePolicy.BLUETOOTH_STATE_ON,
                isListenerActive = true
            )
        )

        // Permission revoked while service was parked -> stop service cleanly
        assertEquals(
            WearBridgeLifecycleAction.STOP_SERVICE,
            WearBridgeLifecyclePolicy.evaluateAdapterStateChange(
                wearBridgeEnabled = true,
                hasBluetoothConnectPermission = false,
                adapterState = WearBridgeLifecyclePolicy.BLUETOOTH_STATE_ON,
                isListenerActive = false
            )
        )
    }

    @Test
    fun watchMemoIngestDispatchesStandaloneCloudSyncWithVaultParity() {
        val collections = Collections.synchronizedSet(mutableSetOf("/dav"))
        val uploadedPaths = Collections.synchronizedList(mutableListOf<String>())
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val method = ex.requestMethod.uppercase()
                val rawPath = ex.requestURI.rawPath
                when (method) {
                    "MKCOL" -> {
                        collections.add(rawPath.trimEnd('/'))
                        ex.sendResponseHeaders(201, -1)
                    }
                    "PUT" -> {
                        ex.requestBody.readBytes()
                        uploadedPaths.add(rawPath)
                        ex.sendResponseHeaders(201, -1)
                    }
                    else -> ex.sendResponseHeaders(405, -1)
                }
                ex.close()
            }
            start()
        }
        server = srv
        val port = srv.address.port

        val storageDir = tempFolder.newFolder("AIMRecorder", "All")
        val storage = RecordingStorageManager(storageDir)
        val audioBytes = "WATCH-WRIST-MEMO-AAC-BYTES".toByteArray(StandardCharsets.UTF_8)
        val sha = SidecarStorageContract.computeSha256Hex(audioBytes)
        val manifest = WearMemoManifest(
            transferId = "wear_sync_parity_1",
            watchDeviceName = "Pixel Watch 3",
            startedAtEpochMs = 1798600000000L,
            durationMs = 9_400L,
            audioSha256 = sha,
            totalBytes = audioBytes.size.toLong(),
            bookmarks = listOf(WearBookmarkDto(offsetMs = 3_100L, label = "Action Item"))
        )

        val merged = WearSidecarMerger.mergeIncomingWatchMemo(
            storageManager = storage,
            manifest = manifest,
            audioBytes = audioBytes,
            enableProvenanceChain = true
        )
        assertTrue(merged.accepted && !merged.duplicate)
        val audioFile = merged.audioFile!!
        val sidecarFile = merged.sidecarFile
        val metadata = merged.metadata!!

        val syncConfig = RecorderAppConfig(
            standaloneSyncType = "webdav",
            standaloneSyncUrl = "http://127.0.0.1:$port/dav",
            standaloneSyncUsername = "brian",
            standaloneSyncSecret = "dav-token",
            standaloneSyncEncryptEnabled = false,
            syncVaultRecordings = false
        )

        assertTrue(VaultFilterPolicy.shouldAllowExternalSync(metadata, syncConfig.syncVaultRecordings))
        val uploadRes = StandaloneSyncCoordinator.executeSync(syncConfig, audioFile, sidecarFile, metadata)
        assertNotNull(uploadRes)
        assertTrue("Watch memo standalone sync failed: ${uploadRes!!.message}", uploadRes.success)
        assertEquals(2, uploadRes.uploadedCount)
        assertTrue(uploadedPaths.any { it.endsWith(audioFile.name) })
        assertTrue(uploadedPaths.any { it.contains("/.props/") && it.endsWith(".json") })

        // Vault-locked metadata must be suppressed by VaultFilterPolicy + StandaloneSyncCoordinator
        val vaultMeta = metadata.copy(vaultLocked = true)
        assertFalse(VaultFilterPolicy.shouldAllowExternalSync(vaultMeta, syncConfig.syncVaultRecordings))
        assertNull(StandaloneSyncCoordinator.executeSync(syncConfig, audioFile, sidecarFile, vaultMeta))
    }
}
