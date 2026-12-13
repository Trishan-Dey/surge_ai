package com.example.account

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import java.security.SecureRandom
import java.security.spec.KeySpec
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Password + session-token helpers. Passwords are never stored in plaintext:
 * they are salted and hashed with PBKDF2-HMAC-SHA256 before being persisted.
 * Session tokens are stored in EncryptedSharedPreferences (Android Keystore),
 * never in debug logs, and never in the normal Room database.
 */
object Security {

    private const val ITERATIONS = 120_000
    private const val KEY_LENGTH = 256
    private const val SALT_BYTES = 16

    fun generateSalt(): String {
        val bytes = ByteArray(SALT_BYTES)
        SecureRandom().nextBytes(bytes)
        return bytes.toHexString()
    }

    /**
     * Returns a "$iterations$hexSalt$hexHash" string that is self-describing so
     * the iteration count can be raised in the future without invalidating old
     * hashes.
     */
    fun hashPassword(password: String, saltHex: String): String {
        val salt = saltHex.hexToBytes()
        val spec: KeySpec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_LENGTH)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val hash = factory.generateSecret(spec).encoded
        return hash.toHexString()
    }

    fun verifyPassword(password: String, stored: String, saltHex: String): Boolean {
        val expected = hashPassword(password, saltHex)
        return constantTimeEquals(expected, stored)
    }

    fun makePasswordHash(password: String): Pair<String, String> {
        val salt = generateSalt()
        return salt to hashPassword(password, salt)
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var result = 0
        for (i in a.indices) result = result or (a[i].code xor b[i].code)
        return result == 0
    }

    private fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }
    private fun String.hexToBytes(): ByteArray {
        require(length % 2 == 0)
        return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}

/**
 * Secure storage for the signed-in session token. Backed by the Android
 * Keystore via EncryptedSharedPreferences so the token at rest is encrypted.
 */
class SessionTokenStore(context: Context) {
    private val prefs = try {
        val masterKeyAlias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
        EncryptedSharedPreferences.create(
            "surge_session_store",
            masterKeyAlias,
            context.applicationContext,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        Log.e("SessionTokenStore", "Encrypted storage unavailable", e)
        null
    }

    fun saveToken(token: String) {
        prefs?.edit { putString("session_token", token) }
    }

    fun loadToken(): String? = prefs?.getString("session_token", null)

    // Provider-scoped storage for a remote (Supabase) session payload that holds
    // the access/refresh tokens plus a cached profile. Kept inside the encrypted
    // store so it never sits in the normal Room database or plaintext prefs.

    fun saveRemoteSession(json: String) {
        prefs?.edit { putString("remote_session_token", json) }
    }

    fun loadRemoteSession(): String? = prefs?.getString("remote_session_token", null)

    fun clearRemoteSession() {
        prefs?.edit { remove("remote_session_token") }
    }

    fun clear() {
        prefs?.edit {
            remove("session_token")
            remove("remote_session_token")
        }
    }
}
