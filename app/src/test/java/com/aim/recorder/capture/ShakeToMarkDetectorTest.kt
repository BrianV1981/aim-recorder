package com.aim.recorder.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class ShakeToMarkDetectorTest {

    @Test
    fun ignoresStationaryGravityAndNormalWalkingPocketMovement() {
        val detector = ShakeToMarkDetector()

        // Stationary handset at various orientations (gravity vector = ~9.81 m/s^2).
        assertFalse(detector.onAccelerometerSample(0f, 0f, 9.81f, 0L))
        assertFalse(detector.onAccelerometerSample(9.81f, 0f, 0f, 20L))
        assertFalse(detector.onAccelerometerSample(5.66f, 5.66f, 5.66f, 40L))

        // Simulate 200 samples of brisk walking / pocket jostling (up to ~6 m/s^2 linear).
        for (i in 1..200) {
            val tMs = 100L + i * 20L
            val gait = (sin(i * 0.35) * 5.2).toFloat()
            val lateral = (sin(i * 0.17) * 2.5).toFloat()
            assertFalse(
                "Walking sample $i should not trigger shake",
                detector.onAccelerometerSample(lateral, gait, 9.81f + gait * 0.4f, tMs)
            )
        }
        assertEquals(0, detector.triggerCount)
    }

    @Test
    fun firesOnDeliberateShakeAndEnforcesDebounceCooldown() {
        val detector = ShakeToMarkDetector(
            ShakeDetectorConfig(thresholdMetersPerSecSq = 14.0f, debounceMs = 1_800L)
        )

        // Deliberate brisk shake (~16.2 m/s^2 linear acceleration).
        assertTrue(detector.onAccelerometerSample(26.0f, 0f, 0f, 1_000L))
        assertEquals(1, detector.triggerCount)

        // Burst of follow-through spikes during the same shake gesture must be debounced.
        for (offsetMs in 20L..1_780L step 40L) {
            assertFalse(
                "Sample at +$offsetMs ms should be debounced",
                detector.onAccelerometerSample(-28.0f, 4.0f, 9.81f, 1_000L + offsetMs)
            )
        }
        assertEquals(1, detector.triggerCount)

        // Once cooldown (>= 1,800 ms) has elapsed, a second deliberate shake triggers cleanly.
        assertTrue(detector.onAccelerometerSample(25.5f, 3.0f, 0f, 2_800L))
        assertEquals(2, detector.triggerCount)
    }

    @Test
    fun sensitivityPresetsControlTriggerThresholdAndResetClearsCooldown() {
        val sensitive = ShakeToMarkDetector(
            ShakeDetectorConfig(thresholdMetersPerSecSq = ShakeSensitivity.SENSITIVE.thresholdMetersPerSecSq)
        )
        val firm = ShakeToMarkDetector(
            ShakeDetectorConfig(thresholdMetersPerSecSq = ShakeSensitivity.FIRM.thresholdMetersPerSecSq)
        )

        // ~12.2 m/s^2 linear acceleration -> triggers Sensitive (11.5), ignored by Firm (18.0).
        assertTrue(sensitive.onAccelerometerSample(22.0f, 0f, 0f, 0L))
        assertFalse(firm.onAccelerometerSample(22.0f, 0f, 0f, 0L))

        // After reset(), immediate trigger works without waiting for debounce.
        sensitive.reset()
        assertEquals(0, sensitive.triggerCount)
        assertTrue(sensitive.onAccelerometerSample(22.0f, 0f, 0f, 50L))
    }
}
