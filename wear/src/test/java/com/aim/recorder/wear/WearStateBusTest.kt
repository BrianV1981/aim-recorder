package com.aim.recorder.wear

import com.aim.recorder.wear.protocol.WearTelemetrySnapshot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WearStateBusTest {

    @Before
    fun setUp() {
        WearStateBus.resetForTest()
    }

    @After
    fun tearDown() {
        WearStateBus.resetForTest()
    }

    @Test
    fun tracksWristRecordingLifecycleAndTimestampedBookmarks() {
        val initial = WearStateBus.state.value
        assertFalse(initial.isWristRecording)
        assertEquals(0L, initial.wristElapsedMs)
        assertTrue(initial.wristBookmarks.isEmpty())
        assertEquals("OLED READY · AAC-LC 48k", initial.statusBanner)

        // Elapsed ticks and bookmark requests while idle must be ignored.
        WearStateBus.onWristElapsed(4_500L)
        assertEquals(0L, WearStateBus.state.value.wristElapsedMs)
        assertNull(WearStateBus.addWristBookmark("Should Ignore"))
        assertTrue(WearStateBus.state.value.wristBookmarks.isEmpty())

        // Start wrist capture
        WearStateBus.onWristRecordingStarted()
        assertTrue(WearStateBus.state.value.isWristRecording)
        assertEquals("WRIST REC · 48k M4A", WearStateBus.state.value.statusBanner)

        // Advance elapsed timer and capture bookmarks at exact timestamps
        WearStateBus.onWristElapsed(3_250L)
        val mark1 = WearStateBus.addWristBookmark(createdAtIso = "2026-12-30T08:00:03Z")
        assertNotNull(mark1)
        assertEquals(3_250L, mark1!!.offsetMs)
        assertEquals("Wrist Mark #1", mark1.label)
        assertEquals("2026-12-30T08:00:03Z", mark1.createdAtIso)

        WearStateBus.onWristElapsed(11_800L)
        val mark2 = WearStateBus.addWristBookmark(
            label = "  Serial Number  ",
            createdAtIso = "2026-12-30T08:00:11Z"
        )
        assertNotNull(mark2)
        assertEquals(11_800L, mark2!!.offsetMs)
        assertEquals("Serial Number", mark2.label)

        // Blank custom label falls back to sequential Wrist Mark #N
        WearStateBus.onWristElapsed(19_040L)
        val mark3 = WearStateBus.addWristBookmark(label = "   ")
        assertNotNull(mark3)
        assertEquals(19_040L, mark3!!.offsetMs)
        assertEquals("Wrist Mark #3", mark3.label)
        assertEquals(3, WearStateBus.state.value.wristBookmarks.size)

        // Negative elapsed jitter clamps cleanly to 0 ms
        WearStateBus.onWristElapsed(-250L)
        assertEquals(0L, WearStateBus.state.value.wristElapsedMs)

        // Stopping clears live session fields and publishes pending sync count
        WearStateBus.onWristRecordingStopped(banner = "Saved 19s · syncing...", pendingCount = 2)
        val stopped = WearStateBus.state.value
        assertFalse(stopped.isWristRecording)
        assertEquals(0L, stopped.wristElapsedMs)
        assertTrue(stopped.wristBookmarks.isEmpty())
        assertEquals(2, stopped.pendingSyncCount)
        assertEquals("Saved 19s · syncing...", stopped.statusBanner)

        // Subsequent bookmarks after stop must return null
        assertNull(WearStateBus.addWristBookmark())
    }

    @Test
    fun updatesSyncStateAndPhoneTelemetrySnapshotsCleanly() {
        WearStateBus.updateSyncState(syncing = true, pendingCount = 3, banner = "Syncing 3 memo(s)...")
        assertEquals(true, WearStateBus.state.value.isSyncing)
        assertEquals(3, WearStateBus.state.value.pendingSyncCount)
        assertEquals("Syncing 3 memo(s)...", WearStateBus.state.value.statusBanner)

        // Null banner preserves existing banner while updating counts and clamping negatives
        WearStateBus.updateSyncState(syncing = false, pendingCount = -4, banner = null)
        assertEquals(false, WearStateBus.state.value.isSyncing)
        assertEquals(0, WearStateBus.state.value.pendingSyncCount)
        assertEquals("Syncing 3 memo(s)...", WearStateBus.state.value.statusBanner)

        val snapshot = WearTelemetrySnapshot(
            status = "RECORDING",
            peerLabel = "+18135550199",
            elapsedMs = 75_400L,
            bookmarkCount = 2,
            updatedAtEpochMs = 1798617600000L
        )
        WearStateBus.updatePhoneTelemetry(snapshot)
        assertEquals("RECORDING", WearStateBus.state.value.phoneTelemetry.status)
        assertEquals("+18135550199", WearStateBus.state.value.phoneTelemetry.peerLabel)
        assertEquals(75_400L, WearStateBus.state.value.phoneTelemetry.elapsedMs)
        assertEquals(2, WearStateBus.state.value.phoneTelemetry.bookmarkCount)
    }

    @Test
    fun computesSampleElapsedAndFormatsTimersDeterministically() {
        assertEquals(0L, WearStateBus.computeElapsedMsFromSamples(0L, 32_000))
        assertEquals(0L, WearStateBus.computeElapsedMsFromSamples(-100L, 32_000))
        assertEquals(0L, WearStateBus.computeElapsedMsFromSamples(16_000L, 0))
        assertEquals(500L, WearStateBus.computeElapsedMsFromSamples(16_000L, 32_000))
        assertEquals(65_250L, WearStateBus.computeElapsedMsFromSamples(2_088_000L, 32_000))

        assertEquals("00:00", WearStateBus.formatWearTimer(-1_500L))
        assertEquals("00:09", WearStateBus.formatWearTimer(9_800L))
        assertEquals("02:05", WearStateBus.formatWearTimer(125_300L))
        assertEquals("1970-01-01T00:01:05Z", WearStateBus.formatUtcIso(65_000L))
    }
}
