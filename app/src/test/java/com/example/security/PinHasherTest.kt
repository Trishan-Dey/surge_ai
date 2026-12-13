package com.example.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the salted, one-way PIN hasher. These are pure JVM tests that
 * deliberately run without Robolectric: they only prove the cryptographic
 * properties (determinism per salt, uniqueness across salts, no plaintext
 * leakage, wrong pins rejected).
 */
class PinHasherTest {

    @Test
    fun `same pin and salt produce a deterministic digest`() {
        val salt = PinHasher.newSalt()
        assertEquals(PinHasher.hash("1234", salt), PinHasher.hash("1234", salt))
    }

    @Test
    fun `stored value is never the raw pin`() {
        val salt = PinHasher.newSalt()
        assertNotEquals("1234", PinHasher.hash("1234", salt))
    }

    @Test
    fun `each run produces a unique salt`() {
        assertNotEquals(PinHasher.newSalt(), PinHasher.newSalt())
    }

    @Test
    fun `same pin with different salts produces different digests`() {
        assertNotEquals(
            PinHasher.hash("1234", PinHasher.newSalt()),
            PinHasher.hash("1234", PinHasher.newSalt())
        )
    }

    @Test
    fun `correct pin verifies against its digest`() {
        val salt = PinHasher.newSalt()
        val digest = PinHasher.hash("6284", salt)
        assertTrue(PinHasher.matches("6284", salt, digest))
    }

    @Test
    fun `wrong pin never verifies`() {
        val salt = PinHasher.newSalt()
        val digest = PinHasher.hash("6284", salt)
        assertFalse(PinHasher.matches("0000", salt, digest))
        assertFalse(PinHasher.matches("6285", salt, digest))
        assertFalse(PinHasher.matches("62845", salt, digest))
    }

    @Test
    fun `digest is stable for the same inputs across calls`() {
        val salt = "0123456789abcdef0123456789abcdef"
        assertEquals(PinHasher.hash("1234", salt), PinHasher.hash("1234", salt))
    }
}