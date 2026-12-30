package com.aim.recorder.capture

import com.aim.recorder.storage.AudioCodecProfile
import com.aim.recorder.storage.RecordingBookmark
import com.aim.recorder.storage.SidecarStorageContract
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class CaptureStatus {
    IDLE,
    PRE_ROLL_ARMED,
    RECORDING,
    PAUSED
}

data class RecordingTelemetryState(
    val status: CaptureStatus = CaptureStatus.IDLE,
    val sourceType: RecordingSourceType? = null,
    val direction: CallDirection = CallDirection.UNKNOWN,
    val peerLabel: String = "",
    val audioSourceActive: String = "VOICE_RECOGNITION",
    val codec: AudioCodecProfile = AudioCodecProfile.DEFAULT,
    val elapsedMs: Long = 0L,
    val preRollBufferedMs: Long = 0L,
    val preRollCapacityMs: Long = 60_000L,
    val vadSkippedMs: Long = 0L,
    val vadSkippingActive: Boolean = false,
    val activeInputDeviceLabel: String = "Built-in Mic",
    val inputRmsDb: Float = -96f,
    val outputRmsDb: Float = -96f,
    val appliedAgcGainDb: Float = 0f,
    val waveformBars: List<Float> = List(WAVEFORM_BAR_COUNT) { 0.04f },
    val bookmarks: List<RecordingBookmark> = emptyList(),
    val isAccessibilityServiceConnected: Boolean = false,
    val isTelephonyMonitorArmed: Boolean = false,
    val activeVoipPackage: String? = null,
    val lastCompletedSummary: String? = null,
    val lastError: String? = null,
    val isMasteringAudio: Boolean = false,
    val masteringStatusLabel: String? = null,
    val isStandaloneSyncRunning: Boolean = false,
    val lastStandaloneSyncSummary: String? = null,
    val lastStandaloneSyncError: String? = null
) {
    companion object {
        const val WAVEFORM_BAR_COUNT = 28
    }
}

/**
 * Pure-JVM reactive state holder synchronizing capture services, notification actions,
 * widgets, and the Compose UI in real time.
 */
object RecordingStateBus {
    private val _state = MutableStateFlow(RecordingTelemetryState())
    val state: StateFlow<RecordingTelemetryState> = _state.asStateFlow()

    fun setAccessibilityConnected(connected: Boolean) {
        _state.update { it.copy(isAccessibilityServiceConnected = connected) }
    }

    fun setTelephonyMonitorArmed(armed: Boolean) {
        _state.update { it.copy(isTelephonyMonitorArmed = armed) }
    }

    fun setActiveVoipPackage(packageName: String?) {
        _state.update { it.copy(activeVoipPackage = packageName) }
    }

    fun onPreRollArmed(
        capacityMs: Long,
        audioSourceActive: String
    ) {
        _state.update {
            it.copy(
                status = CaptureStatus.PRE_ROLL_ARMED,
                sourceType = RecordingSourceType.VOICE_MEMO,
                direction = CallDirection.UNKNOWN,
                peerLabel = "Audio Dashcam (${capacityMs / 1_000L}s RAM)",
                audioSourceActive = audioSourceActive,
                elapsedMs = 0L,
                preRollBufferedMs = 0L,
                preRollCapacityMs = capacityMs.coerceAtLeast(1_000L),
                inputRmsDb = -96f,
                outputRmsDb = -96f,
                appliedAgcGainDb = 0f,
                waveformBars = List(RecordingTelemetryState.WAVEFORM_BAR_COUNT) { 0.04f },
                bookmarks = emptyList(),
                lastError = null
            )
        }
    }

    fun onPreRollTelemetry(
        bufferedMs: Long,
        capacityMs: Long,
        inputRmsDb: Float,
        normalizedLevel: Float
    ) {
        _state.update { current ->
            if (current.status != CaptureStatus.PRE_ROLL_ARMED) return@update current
            current.copy(
                preRollBufferedMs = bufferedMs.coerceAtLeast(0L),
                preRollCapacityMs = capacityMs.coerceAtLeast(1_000L),
                inputRmsDb = inputRmsDb,
                outputRmsDb = inputRmsDb,
                waveformBars = appendWaveformBar(current.waveformBars, normalizedLevel)
            )
        }
    }

    fun onPreRollPromotedToRecording(
        sourceType: RecordingSourceType,
        direction: CallDirection,
        peerLabel: String,
        audioSourceActive: String,
        codec: AudioCodecProfile,
        initialElapsedMs: Long,
        triggerBookmark: RecordingBookmark?,
        activeInputDeviceLabel: String = "Built-in Mic"
    ) {
        _state.update {
            it.copy(
                status = CaptureStatus.RECORDING,
                sourceType = sourceType,
                direction = direction,
                peerLabel = peerLabel,
                audioSourceActive = audioSourceActive,
                codec = codec,
                elapsedMs = initialElapsedMs.coerceAtLeast(0L),
                preRollBufferedMs = 0L,
                vadSkippedMs = 0L,
                vadSkippingActive = false,
                activeInputDeviceLabel = activeInputDeviceLabel,
                bookmarks = listOfNotNull(triggerBookmark),
                lastError = null
            )
        }
    }

    fun onRecordingStarted(
        sourceType: RecordingSourceType,
        direction: CallDirection,
        peerLabel: String,
        audioSourceActive: String,
        codec: AudioCodecProfile,
        activeInputDeviceLabel: String = "Built-in Mic"
    ) {
        _state.update {
            it.copy(
                status = CaptureStatus.RECORDING,
                sourceType = sourceType,
                direction = direction,
                peerLabel = peerLabel,
                audioSourceActive = audioSourceActive,
                codec = codec,
                elapsedMs = 0L,
                preRollBufferedMs = 0L,
                vadSkippedMs = 0L,
                vadSkippingActive = false,
                activeInputDeviceLabel = activeInputDeviceLabel,
                inputRmsDb = -96f,
                outputRmsDb = -96f,
                appliedAgcGainDb = 0f,
                waveformBars = List(RecordingTelemetryState.WAVEFORM_BAR_COUNT) { 0.04f },
                bookmarks = emptyList(),
                lastError = null
            )
        }
    }

    fun onPausedChanged(paused: Boolean) {
        _state.update { current ->
            if (current.status != CaptureStatus.RECORDING && current.status != CaptureStatus.PAUSED) {
                current
            } else {
                current.copy(status = if (paused) CaptureStatus.PAUSED else CaptureStatus.RECORDING)
            }
        }
    }

    fun onFrameTelemetry(
        elapsedMs: Long,
        inputRmsDb: Float,
        outputRmsDb: Float,
        appliedAgcGainDb: Float,
        normalizedLevel: Float,
        vadSkippedMs: Long = 0L,
        vadSkippingActive: Boolean = false
    ) {
        _state.update { current ->
            if (current.status != CaptureStatus.RECORDING) return@update current
            current.copy(
                elapsedMs = elapsedMs,
                inputRmsDb = inputRmsDb,
                outputRmsDb = outputRmsDb,
                appliedAgcGainDb = appliedAgcGainDb,
                vadSkippedMs = vadSkippedMs.coerceAtLeast(0L),
                vadSkippingActive = vadSkippingActive,
                waveformBars = appendWaveformBar(current.waveformBars, normalizedLevel)
            )
        }
    }

    fun addLiveBookmark(
        label: String? = null,
        nowEpochMs: Long = System.currentTimeMillis(),
        attachment: String? = null
    ): RecordingBookmark? {
        var added: RecordingBookmark? = null
        _state.update { current ->
            if (current.status != CaptureStatus.RECORDING && current.status != CaptureStatus.PAUSED) {
                return@update current
            }
            val index = current.bookmarks.size + 1
            val resolvedLabel = label?.trim().takeUnless { it.isNullOrEmpty() } ?: "Bookmark #$index"
            val bookmark = RecordingBookmark(
                offsetMs = current.elapsedMs.coerceAtLeast(0L),
                label = resolvedLabel,
                createdAtIso = SidecarStorageContract.formatUtcIsoTimestamp(nowEpochMs),
                attachment = attachment?.trim()?.takeIf { it.isNotEmpty() }
            )
            added = bookmark
            current.copy(bookmarks = (current.bookmarks + bookmark).sortedBy { it.offsetMs })
        }
        return added
    }

    fun onMasteringStarted(statusLabel: String) {
        _state.update {
            it.copy(
                isMasteringAudio = true,
                masteringStatusLabel = statusLabel
            )
        }
    }

    fun onRecordingStopped(summary: String?, error: String? = null) {
        _state.update {
            it.copy(
                status = CaptureStatus.IDLE,
                sourceType = null,
                direction = CallDirection.UNKNOWN,
                peerLabel = "",
                elapsedMs = 0L,
                preRollBufferedMs = 0L,
                vadSkippedMs = 0L,
                vadSkippingActive = false,
                inputRmsDb = -96f,
                outputRmsDb = -96f,
                appliedAgcGainDb = 0f,
                waveformBars = List(RecordingTelemetryState.WAVEFORM_BAR_COUNT) { 0.04f },
                bookmarks = emptyList(),
                isMasteringAudio = false,
                masteringStatusLabel = null,
                lastCompletedSummary = summary ?: it.lastCompletedSummary,
                lastError = error
            )
        }
    }

    fun onStandaloneSyncStarted(statusLabel: String) {
        _state.update {
            it.copy(
                isStandaloneSyncRunning = true,
                lastStandaloneSyncSummary = statusLabel,
                lastStandaloneSyncError = null
            )
        }
    }

    fun onStandaloneSyncResult(success: Boolean, message: String) {
        _state.update {
            it.copy(
                isStandaloneSyncRunning = false,
                lastStandaloneSyncSummary = if (success) message else it.lastStandaloneSyncSummary,
                lastStandaloneSyncError = if (success) null else message
            )
        }
    }

    fun resetForTest() {
        _state.value = RecordingTelemetryState()
    }

    private fun appendWaveformBar(existing: List<Float>, normalizedLevel: Float): List<Float> {
        return ArrayList<Float>(RecordingTelemetryState.WAVEFORM_BAR_COUNT).apply {
            val startIdx = (existing.size - RecordingTelemetryState.WAVEFORM_BAR_COUNT + 1).coerceAtLeast(0)
            for (i in startIdx until existing.size) {
                add(existing[i])
            }
            while (size < RecordingTelemetryState.WAVEFORM_BAR_COUNT - 1) {
                add(0.04f)
            }
            add(normalizedLevel.coerceIn(0.04f, 1.0f))
        }
    }
}
