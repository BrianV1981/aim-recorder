package com.aim.recorder.wear

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.aim.recorder.wear.protocol.WearMemoManifest
import com.aim.recorder.wear.protocol.WearRemoteCommand
import com.aim.recorder.wear.protocol.WearTransferProtocol
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * 100% FOSS Bluetooth RFCOMM companion client connecting the Wear OS watch directly to
 * A.I.M. Recorder on the paired Android phone with zero Google Play Services.
 */
object WearPhoneSyncClient {

    private const val TAG = "WearPhoneSync"
    const val PENDING_DIR_NAME = "pending_memos"

    fun pendingDir(context: Context): File = File(context.filesDir, PENDING_DIR_NAME).apply {
        if (!exists()) mkdirs()
    }

    fun countPendingMemos(context: Context): Int {
        val files = pendingDir(context).listFiles() ?: return 0
        return files.count { it.isFile && it.name.endsWith(".manifest.json") }
    }

    fun sendRemoteCommandAsync(context: Context, command: WearRemoteCommand, label: String? = null) {
        val appContext = context.applicationContext
        Thread({
            val socket = openPairedPhoneSocket(appContext)
            if (socket == null) {
                WearStateBus.updateSyncState(
                    syncing = false,
                    pendingCount = countPendingMemos(appContext),
                    banner = "Phone bridge offline"
                )
                return@Thread
            }
            try {
                val out = socket.outputStream
                val input = socket.inputStream
                WearTransferProtocol.writeFrame(out, WearTransferProtocol.encodeRemoteCommand(command, label))
                val reply = runCatching { WearTransferProtocol.readFrame(input) }.getOrNull()
                if (reply != null && reply.type == WearTransferProtocol.TYPE_TELEMETRY_SNAPSHOT) {
                    WearStateBus.updatePhoneTelemetry(WearTransferProtocol.decodeTelemetry(reply))
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Remote command failed: ${t.message}")
            } finally {
                runCatching { socket.close() }
            }
        }, "aim-wear-remote").start()
    }

    fun syncPendingMemosAsync(context: Context) {
        val appContext = context.applicationContext
        Thread({
            val dir = pendingDir(appContext)
            val manifests = dir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".manifest.json") }
                ?.sortedBy { it.lastModified() }
                .orEmpty()

            if (manifests.isEmpty()) {
                WearStateBus.updateSyncState(false, 0, "All wrist memos synced")
                return@Thread
            }

            WearStateBus.updateSyncState(true, manifests.size, "Syncing ${manifests.size} memo(s)...")
            val socket = openPairedPhoneSocket(appContext)
            if (socket == null) {
                WearStateBus.updateSyncState(false, manifests.size, "Queued offline (${manifests.size})")
                return@Thread
            }

            var synced = 0
            try {
                val out = socket.outputStream
                val input = socket.inputStream
                for (manifestFile in manifests) {
                    val manifest = runCatching {
                        WearTransferProtocol.json.decodeFromString(
                            WearMemoManifest.serializer(),
                            manifestFile.readText(StandardCharsets.UTF_8)
                        )
                    }.getOrNull() ?: continue

                    val audioFile = File(dir, "${manifest.transferId}.m4a")
                    if (!audioFile.exists()) {
                        runCatching { manifestFile.delete() }
                        continue
                    }

                    val audioBytes = audioFile.readBytes()
                    WearTransferProtocol.writeFrame(out, WearTransferProtocol.encodeManifest(manifest))
                    WearTransferProtocol.chunkAudioBytes(audioBytes).forEach { chunk ->
                        WearTransferProtocol.writeFrame(out, chunk)
                    }
                    WearTransferProtocol.writeFrame(out, WearTransferProtocol.encodeCommit(manifest.transferId))

                    val ackFrame = WearTransferProtocol.readFrame(input)
                    if (ackFrame != null && ackFrame.type == WearTransferProtocol.TYPE_MEMO_ACK) {
                        val ack = WearTransferProtocol.decodeAck(ackFrame)
                        if (ack.accepted) {
                            runCatching { audioFile.delete() }
                            runCatching { manifestFile.delete() }
                            synced++
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Pending memo sync interrupted: ${t.message}")
            } finally {
                runCatching { socket.close() }
            }

            val remaining = countPendingMemos(appContext)
            val msg = if (remaining == 0) {
                "Synced $synced memo(s) to phone"
            } else {
                "Synced $synced · $remaining queued"
            }
            WearStateBus.updateSyncState(false, remaining, msg)
        }, "aim-wear-sync").start()
    }

    @SuppressLint("MissingPermission")
    private fun openPairedPhoneSocket(context: Context): BluetoothSocket? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        if (!adapter.isEnabled) return null

        for (device in adapter.bondedDevices.orEmpty()) {
            val sock = runCatching {
                device.createRfcommSocketToServiceRecord(WearTransferProtocol.SERVICE_UUID).apply {
                    connect()
                }
            }.getOrNull()
            if (sock != null && sock.isConnected) {
                return sock
            }
        }
        return null
    }
}
