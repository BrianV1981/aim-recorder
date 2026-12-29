package com.aim.recorder.dsp

import com.aim.recorder.storage.RecordingBookmark
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioClipEditorTest {

    @Test
    fun trimsAudioAndRemapsSurvivingBookmarks() {
        // 1 second at 1,000 Hz = 1,000 samples (value == sample index)
        val samples = ShortArray(1_000) { it.toShort() }
        val trimmed = AudioClipEditor.trim(samples, sampleRateHz = 1_000, startMs = 200L, endMs = 700L)
        assertEquals(500, trimmed.size)
        assertEquals(200.toShort(), trimmed.first())
        assertEquals(699.toShort(), trimmed.last())

        val bookmarks = listOf(
            RecordingBookmark(offsetMs = 100L, label = "Before"),
            RecordingBookmark(offsetMs = 250L, label = "Inside 1"),
            RecordingBookmark(offsetMs = 650L, label = "Inside 2"),
            RecordingBookmark(offsetMs = 900L, label = "After")
        )
        val remapped = AudioClipEditor.remapBookmarksAfterTrim(bookmarks, startMs = 200L, endMs = 700L)
        assertEquals(2, remapped.size)
        assertEquals(50L, remapped[0].offsetMs)
        assertEquals("Inside 1", remapped[0].label)
        assertEquals(450L, remapped[1].offsetMs)
    }

    @Test
    fun cutsMiddleSectionWithSmoothCrossfadeAndShiftsDownstreamBookmarks() {
        val sampleRate = 1_000
        // 0..399 = +1000, 400..599 = 0 (cut target), 600..999 = +2000
        val samples = ShortArray(1_000) { i ->
            when {
                i < 400 -> 1_000
                i < 600 -> 0
                else -> 2_000
            }
        }

        val cut = AudioClipEditor.cutRange(
            samples = samples,
            sampleRateHz = sampleRate,
            cutStartMs = 400L,
            cutEndMs = 600L,
            crossfadeMs = 10 // 10 samples
        )
        // 400 + 400 - 10 crossfade overlap = 790 samples
        assertEquals(790, cut.size)
        assertEquals(1_000.toShort(), cut[0])
        assertEquals(2_000.toShort(), cut.last())
        // Midpoint of crossfade should be smoothly blended around 1,500
        assertTrue("Crossfade midpoint should blend head and tail", cut[395] in 1_350..1_650)

        val marks = listOf(
            RecordingBookmark(offsetMs = 150L, label = "Early"),
            RecordingBookmark(offsetMs = 500L, label = "Removed"),
            RecordingBookmark(offsetMs = 750L, label = "Late")
        )
        val remapped = AudioClipEditor.remapBookmarksAfterCut(marks, cutStartMs = 400L, cutEndMs = 600L)
        assertEquals(2, remapped.size)
        assertEquals(150L, remapped[0].offsetMs)
        assertEquals(550L, remapped[1].offsetMs)
        assertEquals("Late", remapped[1].label)
    }

    @Test
    fun splicesMultipleClipsResamplesAndRemapsCombinedBookmarks() {
        val clipA = ShortArray(200) { 500 }
        val clipB = ShortArray(300) { 1_500 }
        val spliced = AudioClipEditor.spliceClips(listOf(clipA, clipB), sampleRateHz = 1_000, crossfadeMs = 10)
        assertEquals(490, spliced.size)

        val remapped = AudioClipEditor.remapBookmarksAfterSplice(
            clipDurationsMs = listOf(200L, 300L),
            clipBookmarks = listOf(
                listOf(RecordingBookmark(offsetMs = 50L, label = "A1")),
                listOf(RecordingBookmark(offsetMs = 100L, label = "B1"))
            ),
            crossfadeMs = 10
        )
        assertEquals(2, remapped.size)
        assertEquals(50L, remapped[0].offsetMs)
        assertEquals(290L, remapped[1].offsetMs) // 200 - 10 overlap + 100

        // Linear resample 16 kHz -> 32 kHz doubles sample count cleanly
        val halfRate = shortArrayOf(0, 1000, 2000, 1000)
        val doubled = AudioClipEditor.resampleLinear(halfRate, fromRateHz = 16_000, toRateHz = 32_000)
        assertEquals(8, doubled.size)
        assertArrayEquals(shortArrayOf(0, 500, 1000, 1500), doubled.copyOfRange(0, 4))
    }
}
