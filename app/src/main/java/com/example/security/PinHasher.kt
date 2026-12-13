package com.example.security

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * One-way, salted hashing of the app-lock PIN using PBKDF2 (a standard JCE
 * primitive) so the raw PIN is never persisted anywhere. Each time the PIN
 * is set or changed a fresh random salt is generated, so identical PINs yield
 * completely different stored digests.
 */
object PinHasher {
    private const val ITERATIONS = 60_000
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256
    private val random = SecureRandom()

    fun newSalt(): String {
        val bytes = ByteArray(SALT_BYTES)
        random.nextBytes(bytes)
        return bytes.toHex()
    }

    fun hash(pin: String, saltHex: String): String {
        val salt = saltHex.fromHex()
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val derived = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return derived.toHex()
    }

    /** Timing-safe comparison of a supplied PIN against the stored digest. */
    fun matches(provided: String, saltHex: String, expectedHex: String): Boolean {
        val expected = expectedHex.fromHex()
        return MessageDigest.isEqual(hash(provided, saltHex).fromHex(), expected)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.fromHex(): ByteArray {
        require(length % 2 == 0) { "hex string must have an even length" }
        return ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}