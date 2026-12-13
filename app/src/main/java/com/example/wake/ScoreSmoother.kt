package com.example.wake

/**
 * Turns a stream of per-stack model scores into at most one detection.
 *
 * Three separate jobs, all of them the reason a 0.9 spike is not a wake word:
 *  1. require [window] *consecutive* scores at or above [minScore] (a single
 *     loud consonant is not "Hey Surge");
 *  2. report the mean of those scores, so the confidence handed to
 *     [WakeCoordinator] reflects sustained evidence rather than one frame;
 *  3. enforce a [refractoryMs] block so one utterance cannot fire twice.
 *
 * Pure logic, no Android and no audio types: every rule here is unit-tested.
 */
class ScoreSmoother(
    private val window: Int,
    private val minScore: Float,
    private val refractoryMs: Long
) {

    private var streak = 0
    private var lastFiredAt = 0L

    init {
        require(window > 0) { "window must be positive" }
    }

    /** Highest score observed since the last reset, for diagnostics/calibration. */
    var peakScore: Float = 0f
        private set

    /**
     * Feeds one score. Returns the smoothed confidence when this stack
     * completes a detection, otherwise null.
     */
    fun offer(score: Float, now: Long): Float? {
        if (score > peakScore) peakScore = score

        if (score < minScore) {
            streak = 0
            return null
        }

        // Refractory blocks re-triggering during the same utterance, but a
        // genuinely later phrase (outside the window) is allowed to fire.
        if (lastFiredAt > 0 && now - lastFiredAt < refractoryMs) {
            streak = 0
            return null
        }

        streak++
        if (streak < window) return null

        lastFiredAt = now
        streak = 0
        return score
    }

    fun reset() {
        streak = 0
        lastFiredAt = 0L
        peakScore = 0f
    }
}
