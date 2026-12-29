package com.aim.recorder.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.TimeZone

class RecordingDateGrouperTest {

    private fun fakeEntry(name: String, epochMs: Long): RecordedEntry {
        val sha = SidecarStorageContract.computeSha256Hex(name.toByteArray())
        val meta = SidecarMetadataV2(
            sourceType = "memo",
            direction = "memo",
            startedAtIso = SidecarStorageContract.formatUtcIsoTimestamp(epochMs),
            durationMs = 5_000L,
            sha256 = sha,
            talkerTimestampMs = epochMs
        )
        return RecordedEntry(
            audioFile = File(name),
            sidecarFile = null,
            metadata = meta,
            sizeBytes = 10_000L,
            lastModifiedMs = epochMs
        )
    }

    @Test
    fun groupsRecordingsIntoTodayYesterdaySameYearAndPriorYearSections() {
        val utc = TimeZone.getTimeZone("UTC")
        // Reference "now": 2026-12-28T18:00:00Z (Monday)
        val nowMs = 1798480800000L
        val todayMorning = nowMs - 2 * 3_600_000L
        val todayEarlier = nowMs - 5 * 3_600_000L
        val yesterday = nowMs - 24 * 3_600_000L
        val threeDaysAgo = nowMs - 72 * 3_600_000L
        val priorYear = 1766678400000L // 2025-12-25T16:00:00Z

        val entries = listOf(
            fakeEntry("today_1.m4a", todayMorning),
            fakeEntry("today_2.m4a", todayEarlier),
            fakeEntry("yest.m4a", yesterday),
            fakeEntry("dec25.m4a", threeDaysAgo),
            fakeEntry("prev_year.m4a", priorYear)
        )

        val sections = RecordingDateGrouper.groupByLocalDay(
            entries = entries,
            nowEpochMs = nowMs,
            timeZone = utc
        )

        assertEquals(4, sections.size)
        assertTrue(sections[0].headerLabel.startsWith("TODAY ·"))
        assertEquals(2, sections[0].entries.size)
        assertTrue(sections[1].headerLabel.startsWith("YESTERDAY ·"))
        assertEquals(1, sections[1].entries.size)
        assertEquals("Fri, Dec 25", sections[2].headerLabel)
        assertTrue(sections[3].headerLabel.contains("2025"))
    }
}
