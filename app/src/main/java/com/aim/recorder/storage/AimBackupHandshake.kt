package com.aim.recorder.storage

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.util.Log
import java.io.File

/**
 * Notifies Android MediaStore and sibling A.I.M. ecosystem apps (aim-mobile-backup)
 * the moment an audio recording and its .props JSON sidecar are atomically finalized.
 */
object AimBackupHandshake {
    const val ACTION_RECORDING_FINALIZED = "com.aim.recorder.ACTION_RECORDING_FINALIZED"
    const val EXTRA_AUDIO_PATH = "audio_path"
    const val EXTRA_SIDECAR_PATH = "sidecar_path"
    const val EXTRA_SHA256 = "sha256"
    const val EXTRA_SOURCE_TYPE = "source_type"
    const val EXTRA_DURATION_MS = "duration_ms"

    private const val AIM_BACKUP_PACKAGE = "com.aim.mobilebackup"
    private const val TAG = "AimBackupHandshake"

    fun notifyRecordingFinalized(
        context: Context,
        audioFile: File,
        sidecarFile: File?,
        metadata: SidecarMetadataV2
    ) {
        val paths = listOfNotNull(audioFile.absolutePath, sidecarFile?.absolutePath).toTypedArray()
        runCatching {
            MediaScannerConnection.scanFile(context.applicationContext, paths, null, null)
        }.onFailure { err ->
            Log.w(TAG, "MediaScanner notify failed: ${err.message}")
        }

        // Targeted explicit broadcast to sibling aim-mobile-backup for instant sync wakeup (Phase 4).
        val intent = Intent(ACTION_RECORDING_FINALIZED).apply {
            setPackage(AIM_BACKUP_PACKAGE)
            putExtra(EXTRA_AUDIO_PATH, audioFile.absolutePath)
            putExtra(EXTRA_SIDECAR_PATH, sidecarFile?.absolutePath)
            putExtra(EXTRA_SHA256, metadata.sha256)
            putExtra(EXTRA_SOURCE_TYPE, metadata.sourceType)
            putExtra(EXTRA_DURATION_MS, metadata.durationMs)
        }
        runCatching {
            context.applicationContext.sendBroadcast(intent)
        }.onFailure { err ->
            Log.w(TAG, "Backup handshake broadcast failed: ${err.message}")
        }
    }
}
