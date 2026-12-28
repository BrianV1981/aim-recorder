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
        when (RecordingStateBus.state.value.status) {
            CaptureStatus.IDLE -> {
                RecordingForegroundService.startRecording(
                    context = applicationContext,
                    sourceType = RecordingSourceType.VOICE_MEMO,
                    memoSlug = "quick_memo"
                )
                updateTileVisual(CaptureStatus.RECORDING)
            }

            CaptureStatus.PRE_ROLL_ARMED -> {
                RecordingForegroundService.savePreRoll(
                    context = applicationContext,
                    memoSlug = "preroll_memo",
                    triggerLabel = "Quick Tile Save"
                )
                updateTileVisual(CaptureStatus.RECORDING)
            }

            CaptureStatus.RECORDING,
            CaptureStatus.PAUSED -> {
                RecordingForegroundService.stopRecording(applicationContext)
                updateTileVisual(CaptureStatus.IDLE)
            }
        }
    }

    private fun syncTileVisual() {
        updateTileVisual(RecordingStateBus.state.value.status)
    }

    private fun updateTileVisual(status: CaptureStatus) {
        val tile = qsTile ?: return
        tile.state = if (status == CaptureStatus.IDLE) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        tile.label = when (status) {
            CaptureStatus.IDLE -> "A.I.M. Memo"
            CaptureStatus.PRE_ROLL_ARMED -> "Save Pre-Roll"
            CaptureStatus.RECORDING, CaptureStatus.PAUSED -> "Stop Memo"
        }
        tile.updateTile()
    }
}
