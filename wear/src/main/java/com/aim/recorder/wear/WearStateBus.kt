package com.aim.recorder.wear

import com.aim.recorder.wear.protocol.WearBookmarkDto
import com.aim.recorder.wear.protocol.WearTelemetrySnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class WearCompanionUiState(
    val isWristRecording: Boolean = false,
    val wristElapsedMs: Long = 0L,
    val wristBookmarks: List<WearBookmarkDto> = emptyList(),
    val pendingSyncCount: Int = 0,
    val isSyncing: Boolean = false,
    val phoneTelemetry: WearTelemetrySnapshot = WearTelemetrySnapshot(status = "IDLE"),
    val statusBanner: String = "OLED READY · AAC-LC 48k"
)

object WearStateBus {
    private val _state = MutableStateFlow(WearCompanionUiState())
    val state: StateFlow<WearCompanionUiState> = _state.asStateFlow()

    fun onWristRecordingStarted() {
        _state.update {
            it.copy(
                isWristRecording = true,
                wristElapsedMs = 0L,
                wristBookmarks = emptyList(),
                statusBanner = "WRIST REC · 48k M4A"
            )
        }
    }

    fun onWristElapsed(elapsedMs: Long) {
        _state.update {
            if (!it.isWristRecording) it else it.copy(wristElapsedMs = elapsedMs)
        }
    }

    fun addWristBookmark(label: String? = null, createdAtIso: String? = null): WearBookmarkDto? {
        var created: WearBookmarkDto? = null
        _state.update { current ->
            if (!current.isWristRecording) return@update current
            val idx = current.wristBookmarks.size + 1
            val mark = WearBookmarkDto(
                offsetMs = current.wristElapsedMs.coerceAtLeast(0L),
                label = label?.trim()?.takeIf { it.isNotEmpty() } ?: "Wrist Mark #$idx",
                createdAtIso = createdAtIso
            )
            created = mark
            current.copy(wristBookmarks = current.wristBookmarks + mark)
        }
        return created
    }

    fun onWristRecordingStopped(banner: String, pendingCount: Int) {
        _state.update {
            it.copy(
                isWristRecording = false,
                wristElapsedMs = 0L,
                wristBookmarks = emptyList(),
                pendingSyncCount = pendingCount,
                statusBanner = banner
            )
        }
    }

    fun updateSyncState(syncing: Boolean, pendingCount: Int, banner: String? = null) {
        _state.update {
            it.copy(
                isSyncing = syncing,
                pendingSyncCount = pendingCount,
                statusBanner = banner ?: it.statusBanner
            )
        }
    }

    fun updatePhoneTelemetry(snapshot: WearTelemetrySnapshot) {
        _state.update { it.copy(phoneTelemetry = snapshot) }
    }
}
