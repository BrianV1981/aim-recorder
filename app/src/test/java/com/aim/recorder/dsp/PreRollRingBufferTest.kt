package com.aim.recorder.dsp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PreRollRingBufferTest {

    @Test
    fun retainsExactChronologicalOrderBeforeCapacityIsReached() {
        val buffer = PreRollRingBuffer(sampleRateHz = 10, maxDurationSeconds = 1)
        assertEquals(10, buffer.capacitySamples)
        assertEquals(0, buffer.bufferedSamples)

        buffer.write(shortArrayOf(1, 2, 3, 4))
        buffer.write(shortArrayOf(5, 6))

        assertEquals(6, buffer.bufferedSamples)
        assertEquals(600L, buffer.bufferedDurationMs)
        assertArrayEquals(shortArrayOf(1, 2, 3, 4, 5, 6), buffer.snapshotInOrder())
        // snapshotInOrder must not clear buffered samples.
        assertEquals(6, buffer.bufferedSamples)
    }

    @Test
    fun wrapsCircularlyAndRetainsMostRecentExactSampleCount() {
        val buffer = PreRollRingBuffer(sampleRateHz = 4, maxDurationSeconds = 2) // capacity = 8
        buffer.write(shortArrayOf(1, 2, 3, 4, 5))
        buffer.write(shortArrayOf(6, 7, 8, 9, 10)) // wraps across end -> [3, 4, 5, 6, 7, 8, 9, 10]
        buffer.write(shortArrayOf(11, 12, 13))     // wraps again -> [6, 7, 8, 9, 10, 11, 12, 13]

        assertEquals(8, buffer.bufferedSamples)
        assertEquals(2_000L, buffer.bufferedDurationMs)

        val drained = buffer.drainInOrder()
        assertArrayEquals(shortArrayOf(6, 7, 8, 9, 10, 11, 12, 13), drained)
        assertEquals(0, buffer.bufferedSamples)
        assertArrayEquals(ShortArray(0), buffer.drainInOrder())
    }

    @Test
    fun singleWriteLargerThanCapacityRetainsExactTrailingWindow() {
        val buffer = PreRollRingBuffer(sampleRateHz = 5, maxDurationSeconds = 1) // capacity = 5
        val bigChunk = ShortArray(12) { (it + 100).toShort() }
        buffer.write(bigChunk, bigChunk.size)

        assertEquals(5, buffer.bufferedSamples)
        assertArrayEquals(shortArrayOf(107, 108, 109, 110, 111), buffer.drainInOrder())
    }

    @Test
    fun respectsExplicitLengthParameterSmallerThanSourceArray() {
        val buffer = PreRollRingBuffer(sampleRateHz = 10, maxDurationSeconds = 1)
        val scratch = shortArrayOf(10, 20, 30, 999, 999)
        buffer.write(scratch, length = 3)

        assertEquals(3, buffer.bufferedSamples)
        assertArrayEquals(shortArrayOf(10, 20, 30), buffer.drainInOrder())
    }

    @Test
    fun steadyStateStreamingMatchesExpectedRamFootprintAndExactTail() {
        val sampleRate = 32_000
        val buffer60s = PreRollRingBuffer(sampleRateHz = sampleRate, maxDurationSeconds = 60)
        assertEquals(3_840_000L, buffer60s.estimatedRamBytes)

        // Stream 100 chunks of 20 ms into a 1s buffer (2.0 seconds total) and verify exact last 1.0 second.
        val small = PreRollRingBuffer(sampleRateHz = 1_000, maxDurationSeconds = 1)
        val frame = ShortArray(20)
        var seq = 1
        repeat(100) {
            for (i in frame.indices) {
                frame[i] = (seq++ % 30_000).toShort()
            }
            small.write(frame, frame.size)
        }
        assertEquals(1_000, small.bufferedSamples)
        val drained = small.drainInOrder()
        assertEquals(1_000, drained.size)
        assertEquals(1001.toShort(), drained.first())
        assertEquals(2000.toShort(), drained.last())
    }
}
