package com.example.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthValidatorTest {

    @Test
    fun validEmail_accepted() {
        assertTrue(AuthValidator.isValidEmail("deytrishan2510@gmail.com"))
        assertTrue(AuthValidator.isValidEmail("user+tag@example.co"))
        assertTrue(AuthValidator.isValidEmail("a.b_c@sub.domain.org"))
    }

    @Test
    fun invalidEmail_rejected() {
        assertTrue(!AuthValidator.isValidEmail("not-an-email"))
        assertTrue(!AuthValidator.isValidEmail("a@b"))
        assertTrue(!AuthValidator.isValidEmail("a@.com"))
        assertTrue(!AuthValidator.isValidEmail(""))
        assertTrue(!AuthValidator.isValidEmail("   "))
    }

    @Test
    fun weakPassword_rejected() {
        assertTrue(!AuthValidator.isStrongPassword("short"))
        assertTrue(!AuthValidator.isStrongPassword("1234567"))
    }

    @Test
    fun strongPassword_accepted() {
        assertTrue(AuthValidator.isStrongPassword("12345678"))
        assertTrue(AuthValidator.isStrongPassword("a-very-long-passphrase"))
    }

    @Test
    fun createValidation_catchesMismatch() {
        val error = AuthValidator.validateCreate("ok@example.com", "password1", "password2")
        assertEquals(AuthError.PasswordsMismatch, error)
    }

    @Test
    fun createValidation_catchesBadEmail() {
        val error = AuthValidator.validateCreate("nope", "password1", "password1")
        assertEquals(AuthError.InvalidEmail, error)
    }

    @Test
    fun createValidation_catchesWeakPassword() {
        val error = AuthValidator.validateCreate("ok@example.com", "abc", "abc")
        assertEquals(AuthError.WeakPassword, error)
    }

    @Test
    fun createValidation_passesOnValidInput() {
        val error = AuthValidator.validateCreate("ok@example.com", "password1", "password1")
        assertNull(error)
    }

    @Test
    fun ageGate_missingBirthYear_rejected() {
        val error = AuthValidator.validateAgeGate(null)
        assertEquals(AuthError.AgeNotProvided, error)
    }

    @Test
    fun ageGate_under13_rejected() {
        val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val error = AuthValidator.validateAgeGate(currentYear - 5)
        assertEquals(AuthError.Underage, error)
    }

    @Test
    fun ageGate_thirteenOrOlder_accepted() {
        val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        assertNull(AuthValidator.validateAgeGate(currentYear - 13))
        assertNull(AuthValidator.validateAgeGate(currentYear - 40))
    }

    @Test
    fun ageGate_impossibleYear_rejected() {
        assertNotNull(AuthValidator.validateAgeGate(1800))
        assertNotNull(AuthValidator.validateAgeGate(java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1))
    }
}
