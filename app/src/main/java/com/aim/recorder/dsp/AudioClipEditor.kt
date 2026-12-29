package com.aim.recorder.dsp

import com.aim.recorder.storage.RecordingBookmark
import kotlin.math.roundToInt

/**
 * Pure-JVM non-destructive PCM-16 audio clip editor supporting Trim, Middle Cut-Out,
 * Multi-Clip Splice/Merge with smooth linear crossfades, linear sample-rate resampling,
 * and exact deterministic bookmark timestamp remapping.
 */
object AudioClipEditor {

    const val DEFAULT_CROSSFADE_MS: Int = 15

    fun msToSampleIndex(ms: Long, sampleRateHz: Int, maxSamples: Int): Int {
        require(sampleRateHz > 0) { "sampleRateHz must be positive" }
        val raw = (ms.coerceAtLeast(0L) * sampleRateHz.toLong()) / 1_000L
        return raw.coerceIn(0L, maxSamples.toLong()).toInt()
    }

    fun samplesToMs(sampleCount: Int, sampleRateHz: Int): Long {
        if (sampleCount <= 0 || sampleRateHz <= 0) return 0L
        return (sampleCount.toLong() * 1_000L) / sampleRateHz.toLong()
    }

    /**
     * Extracts the inclusive-start, exclusive-end range [startMs, endMs) from [samples].
     */
    fun trim(
        samples: ShortArray,
        sampleRateHz: Int,
        startMs: Long,
        endMs: Long
    ): ShortArray {
        if (samples.isEmpty()) return ShortArray(0)
        val startIdx = msToSampleIndex(startMs, sampleRateHz, samples.size)
        val endIdx = msToSampleIndex(endMs, sampleRateHz, samples.size)
        if (endIdx <= startIdx) return ShortArray(0)
        return samples.copyOfRange(startIdx, endIdx)
    }

    /**
     * Excises [cutStartMs, cutEndMs) from [samples] and joins the surviving head and tail
     * with a short linear crossfade to prevent clicks or pops at the splice boundary.
     */
    fun cutRange(
        samples: ShortArray,
        sampleRateHz: Int,
        cutStartMs: Long,
        cutEndMs: Long,
        crossfadeMs: Int = DEFAULT_CROSSFADE_MS
    ): ShortArray {
        if (samples.isEmpty()) return ShortArray(0)
        val cutStart = msToSampleIndex(cutStartMs, sampleRateHz, samples.size)
        val cutEnd = msToSampleIndex(cutEndMs, sampleRateHz, samples.size)
        if (cutEnd <= cutStart) return samples.copyOf()

        val head = samples.copyOfRange(0, cutStart)
        val tail = samples.copyOfRange(cutEnd, samples.size)
        return when {
            head.isEmpty() -> tail
            tail.isEmpty() -> head
            else -> joinTwoWithCrossfade(head, tail, sampleRateHz, crossfadeMs)
        }
    }

    /**
     * Concatenates multiple PCM-16 clips sequentially with smooth linear crossfades across seams.
     */
    fun spliceClips(
        clips: List<ShortArray>,
        sampleRateHz: Int,
        crossfadeMs: Int = DEFAULT_CROSSFADE_MS
    ): ShortArray {
        val nonEmpty = clips.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return ShortArray(0)
        var acc = nonEmpty.first().copyOf()
        for (i in 1 until nonEmpty.size) {
            acc = joinTwoWithCrossfade(acc, nonEmpty[i], sampleRateHz, crossfadeMs)
        }
        return acc
    }

    /**
     * Linear interpolation resampler so clips captured at different rates (e.g. 48 kHz Opus
     * and 32 kHz AAC) splice cleanly into one uniform output stream.
     */
    fun resampleLinear(
        samples: ShortArray,
        fromRateHz: Int,
        toRateHz: Int
    ): ShortArray {
        require(fromRateHz > 0 && toRateHz > 0) { "Sample rates must be positive" }
        if (samples.isEmpty() || fromRateHz == toRateHz) return samples.copyOf()
        val outLen = ((samples.size.toLong() * toRateHz.toLong()) / fromRateHz.toLong())
            .toInt()
            .coerceAtLeast(1)
        val out = ShortArray(outLen)
        val step = fromRateHz.toDouble() / toRateHz.toDouble()
        val lastIdx = samples.size - 1
        for (i in 0 until outLen) {
            val srcPos = i * step
            val i0 = srcPos.toInt().coerceIn(0, lastIdx)
            val i1 = (i0 + 1).coerceAtMost(lastIdx)
            val frac = srcPos - i0
            val interpolated = samples[i0] * (1.0 - frac) + samples[i1] * frac
            out[i] = interpolated.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    /**
     * Retains bookmarks inside [startMs, endMs] and shifts their timestamps relative to [startMs].
     */
    fun remapBookmarksAfterTrim(
        bookmarks: List<RecordingBookmark>,
        startMs: Long,
        endMs: Long
    ): List<RecordingBookmark> {
        if (endMs <= startMs) return emptyList()
        return bookmarks
            .filter { it.offsetMs in startMs..endMs }
            .map { it.copy(offsetMs = (it.offsetMs - startMs).coerceAtLeast(0L)) }
            .sortedBy { it.offsetMs }
    }

    /**
     * Drops bookmarks strictly inside (cutStartMs, cutEndMs) and shifts downstream bookmarks earlier
     * by the excised duration.
     */
    fun remapBookmarksAfterCut(
        bookmarks: List<RecordingBookmark>,
        cutStartMs: Long,
        cutEndMs: Long
    ): List<RecordingBookmark> {
        if (cutEndMs <= cutStartMs) return bookmarks.sortedBy { it.offsetMs }
        val removedMs = cutEndMs - cutStartMs
        return bookmarks
            .filterNot { it.offsetMs > cutStartMs && it.offsetMs < cutEndMs }
            .map { mark ->
                if (mark.offsetMs >= cutEndMs) {
                    mark.copy(offsetMs = (mark.offsetMs - removedMs).coerceAtLeast(0L))
                } else {
                    mark
                }
            }
            .sortedBy { it.offsetMs }
    }

    /**
     * Offsets each spliced clip's bookmarks by cumulative preceding clip duration (accounting for
     * crossfade overlap) and returns a chronologically sorted list.
     */
    fun remapBookmarksAfterSplice(
        clipDurationsMs: List<Long>,
        clipBookmarks: List<List<RecordingBookmark>>,
        crossfadeMs: Int = DEFAULT_CROSSFADE_MS
    ): List<RecordingBookmark> {
        val merged = mutableListOf<RecordingBookmark>()
        var timelineOffsetMs = 0L
        val count = minOf(clipDurationsMs.size, clipBookmarks.size)
        for (i in 0 until count) {
            val dur = clipDurationsMs[i].coerceAtLeast(0L)
            for (mark in clipBookmarks[i]) {
                merged.add(mark.copy(offsetMs = (timelineOffsetMs + mark.offsetMs).coerceAtLeast(0L)))
            }
            val overlap = if (i < count - 1) minOf(crossfadeMs.toLong().coerceAtLeast(0L), dur / 2L) else 0L
            timelineOffsetMs += (dur - overlap).coerceAtLeast(0L)
        }
        return merged.sortedBy { it.offsetMs }
    }

    private fun joinTwoWithCrossfade(
        first: ShortArray,
        second: ShortArray,
        sampleRateHz: Int,
        crossfadeMs: Int
    ): ShortArray {
        val desiredFade = ((crossfadeMs.coerceAtLeast(0).toLong() * sampleRateHz.toLong()) / 1_000L).toInt()
        val fadeSamples = desiredFade.coerceAtMost(minOf(first.size, second.size) / 2)
        if (fadeSamples <= 1) {
            return ShortArray(first.size + second.size).also { out ->
                System.arraycopy(first, 0, out, 0, first.size)
                System.arraycopy(second, 0, out, first.size, second.size)
            }
        }

        val outLen = first.size + second.size - fadeSamples
        val out = ShortArray(outLen)
        val headNonFade = first.size - fadeSamples
        System.arraycopy(first, 0, out, 0, headNonFade)

        for (i in 0 until fadeSamples) {
            val t = i.toFloat() / fadeSamples.toFloat()
            val blended = first[headNonFade + i] * (1f - t) + second[i] * t
            out[headNonFade + i] = blended.roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }

        System.arraycopy(second, fadeSamples, out, first.size, second.size - fadeSamples)
        return out
    }
}
