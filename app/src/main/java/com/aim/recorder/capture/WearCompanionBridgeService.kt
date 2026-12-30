package com.aim.recorder.capture

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.aim.recorder.security.AndroidKeystoreSecretProtector
import com.aim.recorder.security.StandaloneSyncCoordinator
import com.aim.recorder.security.VaultFilterPolicy
import com.aim.recorder.storage.AimBackupHandshake
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.storage.RecordingStorageManager
import com.aim.recorder.storage.WearSidecarMerger
import com.aim.recorder.wear.protocol.WearMemoAck
import com.aim.recorder.wear.protocol.WearMemoManifest
import com.aim.recorder.wear.protocol.WearRemoteCommand
import com.aim.recorder.wear.protocol.WearTelemetrySnapshot
import com.aim.recorder.wear.protocol.WearTransferProtocol
import com.aim.recorder.wear.protocol.WearTransferReassembler
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 100% FOSS phone-side Bluetooth RFCOMM companion bridge for the Wear OS app (com.aim.recorder.wear).
 *
 * Accepts incoming connections from a paired Galaxy Watch or Pixel Watch with zero Google Play
 * Services dependencies:
 * 1) Receives live wrist remote commands (Pause/Resume, +Mark, Stop, Telemetry).
 * 2) Streams back current RecordingStateBus telemetry snapshots.
 * 3) Receives offline wrist AAC-LC (.m4a) memos, merges into Documents/AIMRecorder/All + .props,
 *    seals into ProvenanceChainLedger, and fires AimBackupHandshake + StandaloneSyncCoordinator.
 * 4) Recovers its RFCOMM BluetoothServerSocket automatically across Bluetooth OFF -> ON cycles.
 */
class WearCompanionBridgeService : Service() {

    private val serviceActive = AtomicBoolean(false)
    private val listenerLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var serverSocket: BluetoothServerSocket? = null
    private var acceptThread: Thread? = null
    private var receiverRegistered: Boolean = false

    private val reconnectRunnable = Runnable {
        if (serviceActive.get()) {
            reconcileBridgeState()
        }
    }

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val adapterState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            handleBluetoothStateChanged(adapterState)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        serviceActive.set(true)
        registerBluetoothStateReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                shutdownBridge()
                stopSelf()
                return START_NOT_STICKY
            }

            else -> {
                serviceActive.set(true)
                registerBluetoothStateReceiver()
                reconcileBridgeState()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        shutdownBridge()
        super.onDestroy()
    }

    private fun registerBluetoothStateReceiver() {
        if (receiverRegistered) return
        runCatching {
            ContextCompat.registerReceiver(
                this,
                bluetoothStateReceiver,
                IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_EXPORTED
            )
            receiverRegistered = true
        }.onFailure { err ->
            Log.w(TAG, "Unable to register Bluetooth state receiver: ${err.message}")
        }
    }

    private fun unregisterBluetoothStateReceiver() {
        if (!receiverRegistered) return
        receiverRegistered = false
        runCatching { unregisterReceiver(bluetoothStateReceiver) }
    }

    private fun reconcileBridgeState() {
        mainHandler.removeCallbacks(reconnectRunnable)
        val config = AndroidKeystoreSecretProtector.openSettingsStore(applicationContext).load()
        val hasPermission = hasBluetoothConnectPermission(this)
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter

        val action = synchronized(listenerLock) {
            WearBridgeLifecyclePolicy.evaluateStartupOrEnsure(
                wearBridgeEnabled = config.wearCompanionBridgeEnabled,
                hasBluetoothConnectPermission = hasPermission,
                hasBluetoothHardware = adapter != null,
                isAdapterEnabled = adapter?.isEnabled == true,
                isListenerActive = isListenerActiveLocked()
            )
        }
        applyLifecycleAction(action, adapter)
    }

    private fun handleBluetoothStateChanged(adapterState: Int) {
        mainHandler.removeCallbacks(reconnectRunnable)
        val config = AndroidKeystoreSecretProtector.openSettingsStore(applicationContext).load()
        val hasPermission = hasBluetoothConnectPermission(this)
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter

        val action = synchronized(listenerLock) {
            WearBridgeLifecyclePolicy.evaluateAdapterStateChange(
                wearBridgeEnabled = config.wearCompanionBridgeEnabled,
                hasBluetoothConnectPermission = hasPermission,
                adapterState = adapterState,
                isListenerActive = isListenerActiveLocked()
            )
        }
        applyLifecycleAction(action, adapter)
    }

    private fun applyLifecycleAction(
        action: WearBridgeLifecycleAction,
        adapter: BluetoothAdapter?
    ) {
        when (action) {
            WearBridgeLifecycleAction.NO_OP -> Unit

            WearBridgeLifecycleAction.OPEN_RFCOMM_LISTENER -> {
                if (adapter != null) {
                    openRfcommListener(adapter)
                }
            }

            WearBridgeLifecycleAction.PARK_WAITING_FOR_BLUETOOTH -> {
                Log.i(TAG, "Bluetooth disabled; parking RFCOMM listener until Bluetooth turns ON")
                closeRfcommListener()
            }

            WearBridgeLifecycleAction.STOP_SERVICE -> {
                Log.i(TAG, "Wear companion bridge disabled or unpermitted; stopping service")
                shutdownBridge()
                stopSelf()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openRfcommListener(adapter: BluetoothAdapter) {
        synchronized(listenerLock) {
            if (!serviceActive.get() || isListenerActiveLocked()) return
            closeRfcommListenerLocked()

            val sock = runCatching {
                adapter.listenUsingRfcommWithServiceRecord(
                    WearTransferProtocol.SERVICE_NAME,
                    WearTransferProtocol.SERVICE_UUID
                )
            }.onFailure { err ->
                Log.w(TAG, "Failed to bind RFCOMM server socket: ${err.message}")
            }.getOrNull()

            if (sock == null) {
                scheduleBoundedReconnect()
                return
            }

            serverSocket = sock
            val worker = Thread({
                try {
                    Log.i(TAG, "WearCompanionBridgeService listening on RFCOMM ${WearTransferProtocol.SERVICE_UUID}")
                    while (serviceActive.get() && !Thread.currentThread().isInterrupted) {
                        val client = try {
                            sock.accept()
                        } catch (_: Throwable) {
                            break
                        } ?: break
                        handleWatchClient(client)
                    }
                } finally {
                    onAcceptSocketExited(sock)
                }
            }, "aim-wear-bridge-accept")
            acceptThread = worker
            worker.start()
        }
    }

    private fun onAcceptSocketExited(exitedSocket: BluetoothServerSocket) {
        var shouldRetry = false
        synchronized(listenerLock) {
            if (serverSocket === exitedSocket) {
                runCatching { exitedSocket.close() }
                serverSocket = null
                acceptThread = null
                shouldRetry = serviceActive.get()
            }
        }
        if (shouldRetry) {
            scheduleBoundedReconnect()
        }
    }

    private fun scheduleBoundedReconnect() {
        if (!serviceActive.get()) return
        mainHandler.removeCallbacks(reconnectRunnable)
        mainHandler.postDelayed(reconnectRunnable, RECONNECT_RETRY_DELAY_MS)
    }

    private fun isListenerActiveLocked(): Boolean =
        serverSocket != null && acceptThread?.isAlive == true

    private fun closeRfcommListener() {
        synchronized(listenerLock) {
            closeRfcommListenerLocked()
        }
    }

    private fun closeRfcommListenerLocked() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
    }

    private fun shutdownBridge() {
        serviceActive.set(false)
        mainHandler.removeCallbacksAndMessages(null)
        unregisterBluetoothStateReceiver()
        closeRfcommListener()
    }

    private fun handleWatchClient(socket: BluetoothSocket) {
        val reassembler = WearTransferReassembler()
        try {
            val input = socket.inputStream
            val output = socket.outputStream
            while (serviceActive.get()) {
                val frame = WearTransferProtocol.readFrame(input) ?: break
                when (frame.type) {
                    WearTransferProtocol.TYPE_REMOTE_COMMAND -> {
                        val payload = WearTransferProtocol.decodeRemoteCommand(frame)
                        executeRemoteCommand(payload.command, payload.label)
                        WearTransferProtocol.writeFrame(output, WearTransferProtocol.encodeTelemetry(currentTelemetrySnapshot()))
                    }

                    WearTransferProtocol.TYPE_MEMO_MANIFEST -> {
                        reassembler.begin(WearTransferProtocol.decodeManifest(frame))
                    }

                    WearTransferProtocol.TYPE_MEMO_CHUNK -> {
                        reassembler.appendChunk(WearTransferProtocol.decodeChunk(frame))
                    }

                    WearTransferProtocol.TYPE_MEMO_COMMIT -> {
                        val transferId = WearTransferProtocol.decodeCommit(frame)
                        val ack = runCatching {
                            val (manifest, audioBytes) = reassembler.commit(transferId)
                            ingestWatchMemo(manifest, audioBytes)
                        }.getOrElse { err ->
                            WearMemoAck(transferId = transferId, accepted = false, reason = err.message ?: "commit_error")
                        }
                        WearTransferProtocol.writeFrame(output, WearTransferProtocol.encodeAck(ack))
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Watch client session ended: ${t.message}")
        } finally {
            reassembler.reset()
            runCatching { socket.close() }
        }
    }

    private fun executeRemoteCommand(command: WearRemoteCommand, label: String?) {
        when (command) {
            WearRemoteCommand.PAUSE_OR_RESUME -> RecordingForegroundService.togglePause(applicationContext)
            WearRemoteCommand.ADD_BOOKMARK -> RecordingForegroundService.addBookmark(
                context = applicationContext,
                label = label ?: "Watch Mark",
                triggerHaptic = true
            )

            WearRemoteCommand.STOP_RECORDING -> RecordingForegroundService.stopRecording(applicationContext)
            WearRemoteCommand.REQUEST_TELEMETRY -> Unit
        }
    }

    private fun currentTelemetrySnapshot(): WearTelemetrySnapshot {
        val s = RecordingStateBus.state.value
        return WearTelemetrySnapshot(
            status = s.status.name,
            peerLabel = s.peerLabel,
            elapsedMs = s.elapsedMs,
            bookmarkCount = s.bookmarks.size,
            updatedAtEpochMs = System.currentTimeMillis()
        )
    }

    private fun ingestWatchMemo(
        manifest: WearMemoManifest,
        audioBytes: ByteArray
    ): WearMemoAck {
        val config = AndroidKeystoreSecretProtector.openSettingsStore(applicationContext).load()
        val hasAllFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
        val appExtDir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: filesDir
        val storageLoc = RecordingStorageManager.resolveActiveDirectory(
            externalStorageRoot = Environment.getExternalStorageDirectory(),
            hasAllFilesAccess = hasAllFiles,
            appExternalFilesDir = appExtDir
        )
        val storage = RecordingStorageManager(storageLoc.directory)
        val result = WearSidecarMerger.mergeIncomingWatchMemo(
            storageManager = storage,
            manifest = manifest,
            audioBytes = audioBytes,
            enableProvenanceChain = config.provenanceChainEnabled
        )

        if (result.accepted && !result.duplicate && result.audioFile != null && result.metadata != null) {
            if (VaultFilterPolicy.shouldAllowExternalSync(result.metadata, config.syncVaultRecordings)) {
                AimBackupHandshake.notifyRecordingFinalized(
                    context = applicationContext,
                    audioFile = result.audioFile,
                    sidecarFile = result.sidecarFile,
                    metadata = result.metadata
                )
                StandaloneSyncCoordinator.dispatchAsync(
                    config = config,
                    audioFile = result.audioFile,
                    sidecarFile = result.sidecarFile,
                    metadata = result.metadata
                )
            }
            Log.i(TAG, "Merged Wear OS memo ${result.audioFile.name} (${result.metadata.bookmarks.size} marks)")
        }

        return WearMemoAck(
            transferId = manifest.transferId,
            accepted = result.accepted,
            duplicate = result.duplicate,
            reason = result.reason
        )
    }

    companion object {
        private const val TAG = "WearBridgeService"
        private const val RECONNECT_RETRY_DELAY_MS = 2_500L
        const val ACTION_START = "com.aim.recorder.wearbridge.ACTION_START"
        const val ACTION_STOP = "com.aim.recorder.wearbridge.ACTION_STOP"

        fun hasBluetoothConnectPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }

        /**
         * Idempotently starts WearCompanionBridgeService from Android 14/15-safe entrypoints
         * (AimCallListenerService.onServiceConnected and MainActivity.onCreate) whenever the
         * bridge is enabled in user settings and BLUETOOTH_CONNECT is granted.
         */
        fun ensureStartedIfEnabled(context: Context, appConfig: RecorderAppConfig): Boolean {
            val shouldStart = WearBridgeLifecyclePolicy.shouldAutoStartBridge(
                wearBridgeEnabled = appConfig.wearCompanionBridgeEnabled,
                hasBluetoothConnectPermission = hasBluetoothConnectPermission(context)
            )
            return if (shouldStart) {
                start(context)
            } else {
                false
            }
        }

        fun start(context: Context): Boolean {
            return runCatching {
                context.startService(
                    Intent(context, WearCompanionBridgeService::class.java).setAction(ACTION_START)
                )
                true
            }.onFailure { err ->
                Log.w(TAG, "WearCompanionBridgeService start deferred: ${err.message}")
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, WearCompanionBridgeService::class.java))
            }.onFailure { err ->
                Log.w(TAG, "WearCompanionBridgeService stop warning: ${err.message}")
            }
        }
    }
}
