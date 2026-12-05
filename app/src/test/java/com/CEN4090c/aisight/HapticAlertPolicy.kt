package com.CEN4090c.aisight

/** A confirmed tracked object reduced to the fields needed by the haptic decision logic. */
internal data class HapticSample(val id: Int, val distanceMeters: Float?)

/** Exact, non-repeating phone vibration patterns (wait/buzz/wait/buzz in milliseconds). */
internal enum class HapticTier(val urgency: Int, val waveform: LongArray) {
    DETECTED(1, longArrayOf(0L, 120L)),
    NEAR(2, longArrayOf(0L, 110L, 130L, 110L)),
    CLOSE(3, longArrayOf(0L, 220L, 110L, 220L, 110L, 220L)),
}

/**
 * Pure Kotlin haptic alert policy, independent of Android hardware and system clocks.
 *
 * Policy matches the pre-existing JRL behavior:
 *  - One pulse: distance > 3.0 m, unknown, or invalid.
 *  - Two pulses: 1.5 m < distance <= 3.0 m.
 *  - Three pulses: 0.0 m < distance <= 1.5 m.
 *  - Each track alerts when first seen or on escalation to a closer tier only.
 *  - Among concurrent eligible tracks, the closest tier takes priority.
 *  - General alerts require 1500 ms; close alerts require 650 ms since last alert.
 *  - A track ID removed from the current confirmed-object list is treated as new if
 *    it later returns. The tracker decides which objects are confirmed.
 *
 * All distances are experimental and MUST NOT be used as verified safety warnings.
 */
internal class HapticAlertPolicy {
    companion object {
        const val CLOSE_DISTANCE_M = 1.5f
        const val NEAR_DISTANCE_M = 3.0f
        const val GENERAL_COOLDOWN_MS = 1500L
        const val CLOSE_COOLDOWN_MS = 650L
    }

    private val announcedLevels = mutableMapOf<Int, HapticTier>()
    private var lastAlertTimeMs = -GENERAL_COOLDOWN_MS

    private fun levelFor(distanceMeters: Float?): HapticTier {
        val meters = distanceMeters?.takeIf { it.isFinite() && it > 0f }
            ?: return HapticTier.DETECTED
        return when {
            meters <= CLOSE_DISTANCE_M -> HapticTier.CLOSE
            meters <= NEAR_DISTANCE_M -> HapticTier.NEAR
            else -> HapticTier.DETECTED
        }
    }

    /** Returns the requested pattern, or null if no vibration should occur. */
    @Synchronized
    fun evaluate(
        tracks: List<HapticSample>,
        frameTimeMs: Long,
        vibratorAvailable: Boolean = true,
    ): HapticTier? {
        announcedLevels.keys.retainAll(tracks.map { it.id }.toSet())

        val eligible = tracks.mapNotNull { track ->
            val level = levelFor(track.distanceMeters)
            val previous = announcedLevels[track.id]
            if (previous == null || level.urgency > previous.urgency) {
                track.id to level
            } else null
        }
        if (eligible.isEmpty()) return null

        val topTier = eligible.maxByOrNull { it.second.urgency }!!.second
        val cooldown = if (topTier == HapticTier.CLOSE) CLOSE_COOLDOWN_MS else GENERAL_COOLDOWN_MS
        if (frameTimeMs - lastAlertTimeMs < cooldown) return null
        if (!vibratorAvailable) return null

        lastAlertTimeMs = frameTimeMs
        eligible.filter { it.second == topTier }.forEach { (id, tier) ->
            announcedLevels[id] = tier
        }
        return topTier
    }

    @Synchronized
    fun reset() {
        announcedLevels.clear()
        lastAlertTimeMs = -GENERAL_COOLDOWN_MS
    }
}
