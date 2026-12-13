package com.example.account

import com.example.data.AccountSession
import com.example.data.AccountSessionDao
import com.example.data.AuthAccount
import com.example.data.AuthAccountDao
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.SecureRandom
import java.util.UUID

/**
 * The local development authentication backend. It runs entirely on-device so
 * the full auth pipeline (register, sign in, restore, sign out, delete) works
 * end-to-end and is testable, but it is clearly labeled as a dev backend: a
 * production deployment swaps this class for a real IdP behind the same
 * AuthProvider contract. No cloud keys or admin secrets live in the app.
 *
 * Passwords are only ever stored as salted PBKDF2-HMAC-SHA256 hashes; the
 * session token is held in EncryptedSharedPreferences.
 */
class LocalAuthBackend(
    private val authDao: AuthAccountDao,
    private val sessionDao: AccountSessionDao,
    private val tokenStore: SessionTokenStore
) : AuthProvider {

    private val _session = MutableStateFlow<SurgeAccount?>(null)
    override val session: StateFlow<SurgeAccount?> = _session

    override suspend fun createAccount(
        email: String,
        password: String,
        displayName: String?
    ): AuthResult {
        val cleanedEmail = email.trim()
        val validation = AuthValidator.validateCreate(cleanedEmail, password, password)
        if (validation != null) return AuthResult.Failure(validation)

        if (authDao.findByEmail(cleanedEmail) != null) {
            return AuthResult.Failure(AuthError.AccountExists)
        }

        val (salt, hash) = Security.makePasswordHash(password)
        val userId = "u_" + UUID.randomUUID().toString().replace("-", "")
        val passwordHash = "$salt$$hash"
        return completeSignIn(
            AuthAccount(
                userId = userId,
                email = cleanedEmail,
                passwordHash = passwordHash,
                displayName = displayName?.trim()?.ifBlank { null }
            )
        )
    }

    override suspend fun signIn(email: String, password: String): AuthResult {
        val cleanedEmail = email.trim()
        val validation = AuthValidator.validateSignIn(cleanedEmail, password)
        if (validation != null) return AuthResult.Failure(validation)

        val account = authDao.findByEmail(cleanedEmail)
            ?: return AuthResult.Failure(AuthError.NoAccount)

        val parts = account.passwordHash.split("$")
        if (parts.size < 2) return AuthResult.Failure(AuthError.Unknown)
        val salt = parts[0]
        val storedHash = parts[1]
        if (!Security.verifyPassword(password, storedHash, salt)) {
            return AuthResult.Failure(AuthError.InvalidCredentials)
        }
        return completeSignIn(account)
    }

    private suspend fun completeSignIn(account: AuthAccount): AuthResult {
        tokenStore.saveToken(newToken())
        val profile = SurgeAccount(
            userId = account.userId,
            email = account.email,
            displayName = account.displayName,
            avatarUri = account.avatarUri,
            signedInAt = System.currentTimeMillis()
        )
        sessionDao.upsert(
            AccountSession(
                userId = account.userId,
                email = account.email,
                displayName = account.displayName,
                avatarUri = account.avatarUri,
                signedInAt = profile.signedInAt
            )
        )
        _session.value = profile
        return AuthResult.Success(profile)
    }

    override suspend fun restoreSession(): SurgeAccount? {
        val stored = sessionDao.getSession() ?: return null
        val account = authDao.findById(stored.userId) ?: return null
        val profile = SurgeAccount(
            userId = account.userId,
            email = account.email,
            displayName = account.displayName,
            avatarUri = account.avatarUri,
            signedInAt = stored.signedInAt
        )
        _session.value = profile
        return profile
    }

    override suspend fun signOut() {
        tokenStore.clear()
        sessionDao.clear()
        _session.value = null
    }

    override suspend fun deleteAccount(): AuthResult {
        val current = _session.value ?: return AuthResult.Failure(AuthError.SessionExpired)
        authDao.deleteById(current.userId)
        tokenStore.clear()
        sessionDao.clear()
        _session.value = null
        return AuthResult.Success(
            SurgeAccount(current.userId, current.email, null, null, 0L)
        )
    }

    override suspend fun updateProfile(displayName: String?, avatarUri: String?): AuthResult {
        val current = _session.value ?: return AuthResult.Failure(AuthError.SessionExpired)
        val account = authDao.findById(current.userId) ?: return AuthResult.Failure(AuthError.NoAccount)
        val updated = account.copy(
            displayName = displayName?.trim()?.ifBlank { null },
            avatarUri = avatarUri
        )
        authDao.insert(updated)
        val profile = current.copy(displayName = updated.displayName, avatarUri = updated.avatarUri)
        _session.value = profile
        return AuthResult.Success(profile)
    }

    private fun newToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
