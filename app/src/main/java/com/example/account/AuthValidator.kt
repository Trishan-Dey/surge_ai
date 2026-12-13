package com.example.account

/**
 * Pure, framework-free input validation for the account forms. Keeping this a
 * pure function makes the auth-input rules directly unit-testable.
 */
object AuthValidator {

    private val emailRegex = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

    fun isValidEmail(email: String): Boolean =
        email.trim().isNotBlank() && emailRegex.matches(email.trim())

    fun isStrongPassword(password: String): Boolean = password.length >= 8

    /**
     * COPPA age gate: account creation is only allowed from age 13 up. The age
     * is estimated from the birth year alone (never stored, never transmitted),
     * so the app keeps the PII footprint to the minimum.
     */
    const val MIN_ACCOUNT_AGE = 13

    /** Age estimated from a birth year, or null when the year is missing. */
    fun ageFromBirthYear(birthYear: Int?): Int? {
        if (birthYear == null) return null
        val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        if (birthYear <= 1900 || birthYear > currentYear) return null
        return currentYear - birthYear
    }

    /** Returns an [AuthError] when the birth year does not satisfy the COPPA gate. */
    fun validateAgeGate(birthYear: Int?): AuthError? {
        val age = ageFromBirthYear(birthYear)
        return when {
            age == null -> AuthError.AgeNotProvided
            age < MIN_ACCOUNT_AGE -> AuthError.Underage
            else -> null
        }
    }

    /** Validates the full create-account form. Returns null when all good. */
    fun validateCreate(email: String, password: String, confirm: String): AuthError? {
        if (!isValidEmail(email)) return AuthError.InvalidEmail
        if (!isStrongPassword(password)) return AuthError.WeakPassword
        if (password != confirm) return AuthError.PasswordsMismatch
        return null
    }

    fun validateSignIn(email: String, password: String): AuthError? {
        if (!isValidEmail(email)) return AuthError.InvalidEmail
        if (password.isBlank()) return AuthError.InvalidCredentials
        return null
    }
}
