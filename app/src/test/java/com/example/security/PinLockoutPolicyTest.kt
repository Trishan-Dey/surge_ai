package com.example.security

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Tests for the increasing-failure lockout policy.
 */
class PinLockoutPolicyTest {

    @Test
    fun `no delay before the third failure`() {
        assertEquals(0L, PinLockoutPolicy.delayAfterFailedAttempt(0))
        assertEquals(0L, PinLockoutPolicy.delayAfterFailedAttempt(1))
        assertEquals(0L, PinLockoutPolicy.delayAfterFailedAttempt(2))
    }

    @Test
    fun `delay increases with repeated failures`() {
        assertEquals(5_000L, PinLockoutPolicy.delayAfterFailedAttempt(3))
        assertEquals(15_000L, PinLockoutPolicy.delayAfterFailedAttempt(4))
        assertEquals(30_000L, PinLockoutPolicy.delayAfterFailedAttempt(5))
    }

    @Test
    fun `delay caps at one minute and never grows unbounded`() {
        assertEquals(60_000L, PinLockoutPolicy.delayAfterFailedAttempt(6))
        assertEquals(60_000L, PinLockoutPolicy.delayAfterFailedAttempt(100))
    }
}