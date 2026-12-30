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
import com.aim.recorder.wear.protocol.WearRemoteCommand
import com.aim.recorder.wear.protocol.WearTransferProtocol
import java.io.File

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

    fun countPendingMemos(context: Context): Int =
        WearPendingMemoQueue.countPendingMemos(pendingDir(context))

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
            val pendingBefore = WearPendingMemoQueue.countPendingMemos(dir)
            val manifestFiles = WearPendingMemoQueue.listPendingManifestFiles(dir)

            if (manifestFiles.isEmpty()) {
                WearStateBus.updateSyncState(false, 0, "All wrist memos synced")
                return@Thread
            }

            if (pendingBefore == 0) {
                // Only orphaned/corrupt manifests exist; let queue prune without requiring RFCOMM.
                val summary = WearPendingMemoQueue.drainQueueOverStream(
                    pendingDir = dir,
                    input = java.io.ByteArrayInputStream(ByteArray(0)),
                    output = java.io.ByteArrayOutputStream()
                )
                WearStateBus.updateSyncState(false, summary.remaining, WearPendingMemoQueue.formatPostSyncBanner(summary))
                return@Thread
            }

            WearStateBus.updateSyncState(true, pendingBefore, "Syncing $pendingBefore memo(s)...")
            val socket = openPairedPhoneSocket(appContext)
            if (socket == null) {
                WearStateBus.updateSyncState(false, pendingBefore, "Queued offline ($pendingBefore)")
                return@Thread
            }

            val summary = try {
                WearPendingMemoQueue.drainQueueOverStream(
                    pendingDir = dir,
                    input = socket.inputStream,
                    output = socket.outputStream
                )
            } catch (t: Throwable) {
                Log.w(TAG, "Pending memo sync interrupted: ${t.message}")
                WearQueueSyncSummary(
                    attempted = pendingBefore,
                    synced = 0,
                    remaining = WearPendingMemoQueue.countPendingMemos(dir)
                )
            } finally {
                runCatching { socket.close() }
            }

            WearStateBus.updateSyncState(
                syncing = false,
                pendingCount = summary.remaining,
                banner = WearPendingMemoQueue.formatPostSyncBanner(summary)
            )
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
