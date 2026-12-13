package com.example.account

import kotlinx.coroutines.flow.StateFlow
import java.security.SecureRandom

/**
 * A signed-in Surge account's profile, as surfaced to the UI and to the sidebar
 * avatar. It never carries tokens or other secrets.
 */
data class SurgeAccount(
    val userId: String,
    val email: String,
    val displayName: String?,
    val avatarUri: String?,
    val signedInAt: Long
) {
    /** One character initial, derived from display name, then email, else null. */
    val initial: String?
        get() = displayName?.trim()?.firstOrNull()?.uppercaseChar()?.toString()
            ?: email.trim().firstOrNull()?.uppercaseChar()?.toString()
}

sealed class AuthError(val userMessage: String) {
    object InvalidEmail : AuthError("Please enter a valid email address.")
    object WeakPassword : AuthError("Password must be at least 8 characters.")
    object PasswordsMismatch : AuthError("Passwords do not match.")
    object AgeNotProvided : AuthError("Please select your birth year to create an account.")
    object Underage : AuthError("You must be at least 13 years old to create an account.")
    object AccountExists : AuthError("An account with that email already exists. Try signing in instead.")
    object NoAccount : AuthError("No account found with that email. Would you like to create one?")
    object InvalidCredentials : AuthError("The email or password is incorrect.")
    object Network : AuthError("No connection. Check your network and try again.")
    object Server : AuthError("Something went wrong on our side. Please try again shortly.")
    object SessionExpired : AuthError("Your session has expired. Please sign in again.")
    object Unknown : AuthError("Something went wrong. Please try again.")
}

sealed class AuthResult {
    data class Success(val account: SurgeAccount) : AuthResult()
    data class Failure(val error: AuthError) : AuthResult()
}

/**
 * Authentication abstraction. The app talks only to this interface — provider
 * implementation (local development backend today, a real remote IdP later) is
 * isolated behind it. No backend secrets live in the app.
 */
interface AuthProvider {
    val session: StateFlow<SurgeAccount?>

    /** Create a new account (never stores plaintext passwords). */
    suspend fun createAccount(email: String, password: String, displayName: String?): AuthResult

    /** Sign in with existing credentials. */
    suspend fun signIn(email: String, password: String): AuthResult

    /** Restore an existing session/account, if any. Non-blocking of local use. */
    suspend fun restoreSession(): SurgeAccount?

    /** Sign out and invalidate the session. */
    suspend fun signOut()

    /** Delete an account and all of its cloud data. */
    suspend fun deleteAccount(): AuthResult

    /** Update profile fields (used when server supports it). */
    suspend fun updateProfile(displayName: String?, avatarUri: String?): AuthResult
}

private fun newToken(): String {
    val bytes = ByteArray(32)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
}
