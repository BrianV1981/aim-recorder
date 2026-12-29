package com.aim.recorder.capture

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.aim.recorder.security.AndroidKeystoreSecretProtector
import com.aim.recorder.security.StandaloneSyncCoordinator
import com.aim.recorder.security.VaultFilterPolicy
import com.aim.recorder.storage.AimBackupHandshake
import com.aim.recorder.storage.RecordingStorageManager
import com.aim.recorder.storage.WearSidecarMerger
import com.aim.recorder.wear.protocol.WearMemoAck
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
 *    seals into ProvenanceChainLedger, and fires AimBackupHandshake.
 */
class WearCompanionBridgeService : Service() {

    private val running = AtomicBoolean(false)

    @Volatile
    private var serverSocket: BluetoothServerSocket? = null

    @Volatile
    private var acceptThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopBridge()
                stopSelf()
            }

            else -> startBridge()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopBridge()
        super.onDestroy()
    }

    @SuppressLint("MissingPermission")
    private fun startBridge() {
        if (!hasBluetoothConnectPermission(this)) {
            Log.w(TAG, "BLUETOOTH_CONNECT not granted; WearCompanionBridgeService stopped")
            stopSelf()
            return
        }
        if (!running.compareAndSet(false, true)) return

        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            Log.w(TAG, "Bluetooth adapter unavailable or disabled")
            running.set(false)
            stopSelf()
            return
        }

        val sock = runCatching {
            adapter.listenUsingRfcommWithServiceRecord(
                WearTransferProtocol.SERVICE_NAME,
                WearTransferProtocol.SERVICE_UUID
            )
        }.getOrNull()

        if (sock == null) {
            running.set(false)
            stopSelf()
            return
        }

        serverSocket = sock
        val worker = Thread({
            Log.i(TAG, "WearCompanionBridgeService listening on RFCOMM ${WearTransferProtocol.SERVICE_UUID}")
            while (running.get()) {
                val client = runCatching { sock.accept() }.getOrNull() ?: break
                handleWatchClient(client)
            }
        }, "aim-wear-bridge-accept")
        acceptThread = worker
        worker.start()
    }

    private fun stopBridge() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
    }

    private fun handleWatchClient(socket: BluetoothSocket) {
        val reassembler = WearTransferReassembler()
        try {
            val input = socket.inputStream
            val output = socket.outputStream
            while (running.get()) {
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
        manifest: com.aim.recorder.wear.protocol.WearMemoManifest,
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

        fun start(context: Context) {
            context.startService(Intent(context, WearCompanionBridgeService::class.java).setAction(ACTION_START))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, WearCompanionBridgeService::class.java).setAction(ACTION_STOP))
        }
    }
}
