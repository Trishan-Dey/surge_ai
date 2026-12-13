package com.example.security

/**
 * Delay strategy for repeated incorrect PIN attempts.
 *
 * The first few failures are immediate so the user isn't annoyed by one
 * typo; after that a short, strictly increasing delay kicks in. It caps at
 * one minute and is never permanent, so the owner always has a safe recovery
 * path (their own PIN).
 */
object PinLockoutPolicy {
    const val FREE_ATTEMPTS = 3L
    const val MAX_DELAY_MS = 60_000L

    /** Delay to enforce after [failureCount] consecutive incorrect attempts. */
    fun delayAfterFailedAttempt(failureCount: Long): Long = when {
        failureCount < FREE_ATTEMPTS -> 0L
        failureCount == 3L -> 5_000L
        failureCount == 4L -> 15_000L
        failureCount == 5L -> 30_000L
        else -> MAX_DELAY_MS
    }
}