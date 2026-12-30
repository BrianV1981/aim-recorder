package com.aim.recorder.wear

import com.aim.recorder.wear.protocol.WearBookmarkDto
import com.aim.recorder.wear.protocol.WearTelemetrySnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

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
            if (!it.isWristRecording) it else it.copy(wristElapsedMs = elapsedMs.coerceAtLeast(0L))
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
                pendingSyncCount = pendingCount.coerceAtLeast(0),
                statusBanner = banner
            )
        }
    }

    fun updateSyncState(syncing: Boolean, pendingCount: Int, banner: String? = null) {
        _state.update {
            it.copy(
                isSyncing = syncing,
                pendingSyncCount = pendingCount.coerceAtLeast(0),
                statusBanner = banner ?: it.statusBanner
            )
        }
    }

    fun updatePhoneTelemetry(snapshot: WearTelemetrySnapshot) {
        _state.update { it.copy(phoneTelemetry = snapshot) }
    }

    fun resetForTest() {
        _state.value = WearCompanionUiState()
    }

    fun computeElapsedMsFromSamples(encodedSamples: Long, sampleRateHz: Int): Long {
        if (encodedSamples <= 0L || sampleRateHz <= 0) return 0L
        return (encodedSamples * 1_000L) / sampleRateHz.toLong()
    }

    fun formatUtcIso(epochMs: Long): String {
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(epochMs))
    }

    fun formatWearTimer(ms: Long): String {
        val sec = (ms / 1_000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%02d:%02d", sec / 60L, sec % 60L)
    }
}
