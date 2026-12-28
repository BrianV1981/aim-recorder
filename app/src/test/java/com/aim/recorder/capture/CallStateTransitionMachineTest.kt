package com.aim.recorder.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallStateTransitionMachineTest {

    @Test
    fun incomingCallLifecycleStartsOnOffhookAndStopsOnIdle() {
        val sm = CallStateTransitionMachine()

        val ringAction = sm.onCallStateChanged(TelephonyCallState.RINGING, "+17276411296")
        assertEquals(CallTransitionAction.None, ringAction)
        assertFalse(sm.isCallActive())

        val answerAction = sm.onCallStateChanged(TelephonyCallState.OFFHOOK)
        assertTrue(answerAction is CallTransitionAction.StartCellularRecording)
        val start = answerAction as CallTransitionAction.StartCellularRecording
        assertEquals(CallDirection.INCOMING, start.direction)
        assertEquals("+17276411296", start.phoneNumber)
        assertTrue(sm.isCallActive())

        // Duplicate OFFHOOK (e.g., call waiting) is idempotent.
        val dupOffhook = sm.onCallStateChanged(TelephonyCallState.OFFHOOK)
        assertEquals(CallTransitionAction.None, dupOffhook)

        val hangupAction = sm.onCallStateChanged(TelephonyCallState.IDLE)
        assertEquals(CallTransitionAction.StopCellularRecording, hangupAction)
        assertFalse(sm.isCallActive())

        // Duplicate IDLE emits nothing.
        assertEquals(CallTransitionAction.None, sm.onCallStateChanged(TelephonyCallState.IDLE))
    }

    @Test
    fun outgoingCallStartsDirectlyOnOffhookWithoutRinging() {
        val sm = CallStateTransitionMachine()

        val dialAction = sm.onCallStateChanged(TelephonyCallState.OFFHOOK, "7275550199")
        assertTrue(dialAction is CallTransitionAction.StartCellularRecording)
        val start = dialAction as CallTransitionAction.StartCellularRecording
        assertEquals(CallDirection.OUTGOING, start.direction)
        assertEquals("7275550199", start.phoneNumber)

        assertEquals(CallTransitionAction.StopCellularRecording, sm.onCallStateChanged(TelephonyCallState.IDLE))
    }

    @Test
    fun missedIncomingCallNeverStartsOrStopsRecording() {
        val sm = CallStateTransitionMachine()

        assertEquals(CallTransitionAction.None, sm.onCallStateChanged(TelephonyCallState.RINGING, "7275550111"))
        assertEquals(CallTransitionAction.None, sm.onCallStateChanged(TelephonyCallState.IDLE))
        assertFalse(sm.isCallActive())

        // Subsequent outgoing call must not inherit stale RINGING flag or number.
        val nextCall = sm.onCallStateChanged(TelephonyCallState.OFFHOOK)
        val start = nextCall as CallTransitionAction.StartCellularRecording
        assertEquals(CallDirection.OUTGOING, start.direction)
        assertEquals(null, start.phoneNumber)
    }
}
