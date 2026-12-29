package com.aim.recorder.storage

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class FeedDateSection(
    val dayKey: String,
    val headerLabel: String,
    val entries: List<RecordedEntry>
)

/**
 * Pure-JVM local-calendar date grouper for Recordings Feed day dividers.
 * Produces deterministic section headers ("TODAY · Mon, Dec 28", "YESTERDAY · Sun, Dec 27",
 * "Sat, Dec 26", or "Sat, Dec 26, 2025" for prior years).
 */
object RecordingDateGrouper {

    fun resolveEntryEpochMs(entry: RecordedEntry): Long {
        val meta = entry.metadata
        val talkerTs = meta?.talkerTimestampMs
        if (talkerTs != null && talkerTs > 0L) return talkerTs

        val iso = meta?.startedAtIso
        if (!iso.isNullOrBlank()) {
            val parsed = parseUtcIsoEpochMs(iso)
            if (parsed != null && parsed > 0L) return parsed
        }
        return entry.lastModifiedMs.coerceAtLeast(0L)
    }

    fun groupByLocalDay(
        entries: List<RecordedEntry>,
        nowEpochMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.US
    ): List<FeedDateSection> {
        if (entries.isEmpty()) return emptyList()

        val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { this.timeZone = timeZone }
        val sameYearFmt = SimpleDateFormat("EEE, MMM d", locale).apply { this.timeZone = timeZone }
        val diffYearFmt = SimpleDateFormat("EEE, MMM d, yyyy", locale).apply { this.timeZone = timeZone }

        val nowCal = Calendar.getInstance(timeZone, locale).apply { timeInMillis = nowEpochMs }
        val todayKey = keyFmt.format(nowCal.time)
        val currentYear = nowCal.get(Calendar.YEAR)

        val yesterdayCal = (nowCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        val yesterdayKey = keyFmt.format(yesterdayCal.time)

        val buckets = LinkedHashMap<String, MutableList<Pair<Long, RecordedEntry>>>()
        for (entry in entries) {
            val epochMs = resolveEntryEpochMs(entry)
            val key = keyFmt.format(Date(epochMs))
            buckets.getOrPut(key) { mutableListOf() }.add(epochMs to entry)
        }

        return buckets.entries
            .sortedByDescending { it.key }
            .map { (dayKey, items) ->
                val sampleEpochMs = items.first().first
                val itemCal = Calendar.getInstance(timeZone, locale).apply { timeInMillis = sampleEpochMs }
                val itemYear = itemCal.get(Calendar.YEAR)
                val formattedDate = if (itemYear == currentYear) {
                    sameYearFmt.format(itemCal.time)
                } else {
                    diffYearFmt.format(itemCal.time)
                }

                val label = when (dayKey) {
                    todayKey -> "TODAY · $formattedDate"
                    yesterdayKey -> "YESTERDAY · $formattedDate"
                    else -> formattedDate
                }

                FeedDateSection(
                    dayKey = dayKey,
                    headerLabel = label,
                    entries = items.map { it.second }
                )
            }
    }

    private fun parseUtcIsoEpochMs(iso: String): Long? {
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.parse(iso)?.time
        }.getOrNull()
    }
}
