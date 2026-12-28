package com.aim.recorder.capture

enum class TelephonyCallState {
    IDLE,
    RINGING,
    OFFHOOK
}

sealed interface CallTransitionAction {
    data object None : CallTransitionAction
    data class StartCellularRecording(
        val direction: CallDirection,
        val phoneNumber: String?
    ) : CallTransitionAction

    data object StopCellularRecording : CallTransitionAction
}

/**
 * Pure-JVM deterministic state machine mapping Android telephony call states
 * (IDLE / RINGING / OFFHOOK) into idempotent recording start/stop actions.
 */
class CallStateTransitionMachine {
    private var currentState: TelephonyCallState = TelephonyCallState.IDLE
    private var sawRingingBeforeOffhook: Boolean = false
    private var activeCallRecording: Boolean = false
    private var lastKnownNumber: String? = null

    fun onCallStateChanged(
        newState: TelephonyCallState,
        incomingNumber: String? = null
    ): CallTransitionAction {
        if (!incomingNumber.isNullOrBlank()) {
            lastKnownNumber = incomingNumber.trim()
        }

        val action = when (newState) {
            TelephonyCallState.RINGING -> {
                if (!activeCallRecording) {
                    sawRingingBeforeOffhook = true
                }
                CallTransitionAction.None
            }

            TelephonyCallState.OFFHOOK -> {
                if (!activeCallRecording) {
                    activeCallRecording = true
                    val direction = if (sawRingingBeforeOffhook) {
                        CallDirection.INCOMING
                    } else {
                        CallDirection.OUTGOING
                    }
                    CallTransitionAction.StartCellularRecording(
                        direction = direction,
                        phoneNumber = lastKnownNumber
                    )
                } else {
                    // Duplicate OFFHOOK or call-waiting event: keep active session untouched.
                    CallTransitionAction.None
                }
            }

            TelephonyCallState.IDLE -> {
                val shouldStop = activeCallRecording
                activeCallRecording = false
                sawRingingBeforeOffhook = false
                lastKnownNumber = null
                if (shouldStop) {
                    CallTransitionAction.StopCellularRecording
                } else {
                    CallTransitionAction.None
                }
            }
        }

        currentState = newState
        return action
    }

    fun isCallActive(): Boolean = activeCallRecording

    fun reset() {
        currentState = TelephonyCallState.IDLE
        sawRingingBeforeOffhook = false
        activeCallRecording = false
        lastKnownNumber = null
    }
}
