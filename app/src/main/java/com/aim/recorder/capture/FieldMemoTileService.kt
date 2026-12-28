package com.aim.recorder.capture

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * 1-Tap Quick Settings Tile allowing instant Field Voice Memo recording directly from
 * the Android Quick Settings shade or Lock Screen.
 */
class FieldMemoTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileVisual()
    }

    override fun onClick() {
        super.onClick()
        val currentStatus = RecordingStateBus.state.value.status
        if (currentStatus == CaptureStatus.IDLE) {
            RecordingForegroundService.startRecording(
                context = applicationContext,
                sourceType = RecordingSourceType.VOICE_MEMO,
                memoSlug = "quick_memo"
            )
            updateTileState(active = true)
        } else {
            RecordingForegroundService.stopRecording(applicationContext)
            updateTileState(active = false)
        }
    }

    private fun syncTileVisual() {
        val active = RecordingStateBus.state.value.status != CaptureStatus.IDLE
        updateTileState(active)
    }

    private fun updateTileState(active: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (active) "Stop Memo" else "A.I.M. Memo"
        tile.updateTile()
    }
}
