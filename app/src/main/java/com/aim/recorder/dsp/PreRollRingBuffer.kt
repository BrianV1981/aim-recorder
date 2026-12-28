package com.aim.recorder.dsp

/**
 * Pure-JVM circular PCM-16 RAM ring buffer powering the Pre-Roll "Audio Dashcam" mode.
 *
 * Keeps the most recent [maxDurationSeconds] of mono PCM-16 audio strictly in RAM with
 * zero disk writes and zero heap allocations during steady-state [write] calls.
 * At 32 kHz mono PCM-16 (64 KB/sec): 30s = 1.92 MB, 60s = 3.84 MB, 180s = 11.52 MB.
 */
class PreRollRingBuffer(
    val sampleRateHz: Int,
    val maxDurationSeconds: Int
) {
    val capacitySamples: Int
    private val ring: ShortArray
    private var writePos: Int = 0
    private var filledSamples: Int = 0

    init {
        require(sampleRateHz > 0) { "sampleRateHz must be positive" }
        require(maxDurationSeconds > 0) { "maxDurationSeconds must be positive" }
        val total = sampleRateHz.toLong() * maxDurationSeconds.toLong()
        require(total in 1L..Int.MAX_VALUE.toLong()) {
            "Ring buffer sample capacity out of bounds: $total"
        }
        capacitySamples = total.toInt()
        ring = ShortArray(capacitySamples)
    }

    val estimatedRamBytes: Long
        get() = capacitySamples.toLong() * 2L

    val maxDurationMs: Long
        get() = maxDurationSeconds.toLong() * 1_000L

    @get:Synchronized
    val bufferedSamples: Int
        get() = filledSamples

    @get:Synchronized
    val bufferedDurationMs: Long
        get() = (filledSamples.toLong() * 1_000L) / sampleRateHz.toLong()

    /**
     * Appends [length] PCM-16 samples into the circular buffer without allocating.
     * Overwrites the oldest samples once [capacitySamples] is exceeded.
     */
    @Synchronized
    fun write(samples: ShortArray, length: Int = samples.size) {
        val count = length.coerceAtMost(samples.size)
        if (count <= 0) return

        if (count >= capacitySamples) {
            val srcOffset = count - capacitySamples
            System.arraycopy(samples, srcOffset, ring, 0, capacitySamples)
            writePos = 0
            filledSamples = capacitySamples
            return
        }

        val firstPart = minOf(count, capacitySamples - writePos)
        System.arraycopy(samples, 0, ring, writePos, firstPart)
        val remaining = count - firstPart
        if (remaining > 0) {
            System.arraycopy(samples, firstPart, ring, 0, remaining)
        }

        writePos = (writePos + count) % capacitySamples
        filledSamples = (filledSamples + count).coerceAtMost(capacitySamples)
    }

    /**
     * Returns all currently buffered samples in exact chronological order without clearing.
     */
    @Synchronized
    fun snapshotInOrder(): ShortArray {
        if (filledSamples == 0) return ShortArray(0)
        val out = ShortArray(filledSamples)
        val startIndex = if (filledSamples < capacitySamples) 0 else writePos
        val firstPart = minOf(filledSamples, capacitySamples - startIndex)
        System.arraycopy(ring, startIndex, out, 0, firstPart)
        val remaining = filledSamples - firstPart
        if (remaining > 0) {
            System.arraycopy(ring, 0, out, firstPart, remaining)
        }
        return out
    }

    /**
     * Atomically extracts all buffered samples in chronological order and resets the buffer.
     */
    @Synchronized
    fun drainInOrder(): ShortArray {
        val out = snapshotInOrder()
        writePos = 0
        filledSamples = 0
        return out
    }

    @Synchronized
    fun clear() {
        writePos = 0
        filledSamples = 0
    }

    companion object {
        val PRESET_SECONDS: List<Int> = listOf(30, 60, 180)
        const val DEFAULT_DURATION_SECONDS: Int = 60

        fun sanitizeDurationSeconds(seconds: Int): Int {
            return seconds.coerceIn(10, 300)
        }

        fun estimatedMegabytes(sampleRateHz: Int, durationSeconds: Int): Double {
            val bytes = sampleRateHz.toLong() * durationSeconds.toLong() * 2L
            return bytes.toDouble() / (1024.0 * 1024.0)
        }
    }
}
