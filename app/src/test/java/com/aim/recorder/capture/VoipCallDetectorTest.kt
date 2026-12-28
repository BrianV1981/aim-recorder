package com.aim.recorder.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoipCallDetectorTest {

    @Test
    fun startsAndStopsVoipRecordingWhenAllowedAppEntersCommunicationMode() {
        val detector = VoipCallDetector()

        detector.onForegroundPackageChanged("com.whatsapp")
        val start = detector.onCommunicationAudioModeChanged(
            inCommunicationMode = true,
            cellularCallActive = false
        )
        assertTrue(start is VoipTransitionAction.StartVoipRecording)
        val started = start as VoipTransitionAction.StartVoipRecording
        assertEquals("com.whatsapp", started.voipPackage)
        assertEquals("WhatsApp", started.appDisplayName)
        assertTrue(detector.isVoipCallActive())

        // Repeated polling while still in communication mode is idempotent.
        assertEquals(
            VoipTransitionAction.None,
            detector.onCommunicationAudioModeChanged(inCommunicationMode = true, cellularCallActive = false)
        )

        val stop = detector.onCommunicationAudioModeChanged(
            inCommunicationMode = false,
            cellularCallActive = false
        )
        assertEquals(VoipTransitionAction.StopVoipRecording, stop)
        assertFalse(detector.isVoipCallActive())
    }

    @Test
    fun ignoresUnknownPackagesAndDefersWhenCellularCallIsActive() {
        val detector = VoipCallDetector()

        detector.onForegroundPackageChanged("com.example.musicplayer")
        assertEquals(
            VoipTransitionAction.None,
            detector.onCommunicationAudioModeChanged(inCommunicationMode = true, cellularCallActive = false)
        )

        detector.onForegroundPackageChanged("org.thoughtcrime.securesms")
        assertEquals(
            VoipTransitionAction.None,
            detector.onCommunicationAudioModeChanged(inCommunicationMode = true, cellularCallActive = true)
        )
        assertFalse(detector.isVoipCallActive())
        assertEquals("Signal", VoipCallDetector.displayNameForPackage("org.thoughtcrime.securesms"))
        assertEquals("Teams", VoipCallDetector.displayNameForPackage("com.microsoft.teams"))
    }
}
