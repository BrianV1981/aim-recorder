package com.aim.recorder.capture

import kotlin.math.abs
import kotlin.math.sqrt

enum class ShakeSensitivity(
    val key: String,
    val label: String,
    val thresholdMetersPerSecSq: Float
) {
    SENSITIVE("sensitive", "Sensitive", 11.5f),
    BALANCED("balanced", "Balanced", 14.0f),
    FIRM("firm", "Firm", 18.0f);

    companion object {
        fun fromKey(key: String?): ShakeSensitivity {
            return entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: BALANCED
        }
    }
}

data class ShakeDetectorConfig(
    val thresholdMetersPerSecSq: Float = ShakeSensitivity.BALANCED.thresholdMetersPerSecSq,
    val debounceMs: Long = DEFAULT_DEBOUNCE_MS
) {
    init {
        require(thresholdMetersPerSecSq > 0f) { "thresholdMetersPerSecSq must be positive" }
        require(debounceMs >= 0L) { "debounceMs must be non-negative" }
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS: Long = 1_800L
    }
}

/**
 * Pure-JVM 3-axis accelerometer magnitude spike + debounce filter for Shake-to-Mark bookmarks.
 *
 * Computes gravity-removed linear acceleration:
 *   linear = abs(sqrt(ax^2 + ay^2 + az^2) - 9.80665)
 *
 * Ignores resting orientations, desk vibrations, and normal walking/pocket movement,
 * firing exactly once per deliberate shake with a configurable debounce cooldown.
 */
class ShakeToMarkDetector(
    private val config: ShakeDetectorConfig = ShakeDetectorConfig()
) {
    private var lastTriggerTimestampMs: Long = Long.MIN_VALUE
    var triggerCount: Int = 0
        private set

    fun onAccelerometerSample(
        ax: Float,
        ay: Float,
        az: Float,
        timestampMs: Long
    ): Boolean {
        val linearAccel = computeLinearAcceleration(ax, ay, az)
        if (linearAccel < config.thresholdMetersPerSecSq) {
            return false
        }

        if (lastTriggerTimestampMs != Long.MIN_VALUE) {
            val elapsed = timestampMs - lastTriggerTimestampMs
            if (elapsed < config.debounceMs) {
                return false
            }
        }

        lastTriggerTimestampMs = timestampMs
        triggerCount++
        return true
    }

    fun reset() {
        lastTriggerTimestampMs = Long.MIN_VALUE
        triggerCount = 0
    }

    companion object {
        const val STANDARD_GRAVITY_M_S2: Float = 9.80665f

        fun computeLinearAcceleration(ax: Float, ay: Float, az: Float): Float {
            val magnitude = sqrt(ax * ax + ay * ay + az * az)
            return abs(magnitude - STANDARD_GRAVITY_M_S2)
        }
    }
}
