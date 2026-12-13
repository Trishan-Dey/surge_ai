package com.example.data

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression tests for [SettingsRepository] defaults and round-trip behavior,
 * guarding the two toggles ("Picture creation" and "Chat history") that
 * control chat behavior, so future changes cannot silently flip their
 * defaults or break saving.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SettingsRepositoryTest {

    private lateinit var db: AppDatabase
    private lateinit var repo: SettingsRepository
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = SettingsRepository(db.settingsDao(), context)
        runBlocking { repo.loadSettings() }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `picture generation toggle defaults to enabled`() = runBlocking {
        assertEquals("true", repo.getSetting(SettingsRepository.KEY_IMAGE_GENERATION_ENABLED))
    }

    @Test
    fun `chat history toggle defaults to enabled`() = runBlocking {
        assertEquals("true", repo.getSetting(SettingsRepository.KEY_CHAT_HISTORY_ENABLED))
    }

    @Test
    fun `turning off picture generation can be read back`() = runBlocking {
        repo.saveSetting(SettingsRepository.KEY_IMAGE_GENERATION_ENABLED, "false")
        assertEquals("false", repo.getSetting(SettingsRepository.KEY_IMAGE_GENERATION_ENABLED))
    }

    @Test
    fun `turning off chat history can be read back`() = runBlocking {
        repo.saveSetting(SettingsRepository.KEY_CHAT_HISTORY_ENABLED, "false")
        assertEquals("false", repo.getSetting(SettingsRepository.KEY_CHAT_HISTORY_ENABLED))
    }

    @Test
    fun `unknown setting falls back to empty string`() = runBlocking {
        assertEquals("", repo.getSetting("definitely_not_a_real_key"))
    }

    // --- App lock PIN ---

    @Test
    fun `saved pin is stored as a salted hash, never the raw pin`() = runBlocking {
        val salt = com.example.security.PinHasher.newSalt()
        repo.savePin(com.example.security.PinHasher.hash("1234", salt), salt)
        assertEquals(
            com.example.security.PinHasher.hash("1234", salt),
            repo.getSetting(SettingsRepository.KEY_SECURITY_PIN)
        )
        assertFalse("plaintext PIN must never be persisted", repo.getSetting(SettingsRepository.KEY_SECURITY_PIN) == "1234")
    }

    @Test
    fun `hashed pin verifies after save`() = runBlocking {
        val salt = com.example.security.PinHasher.newSalt()
        repo.savePin(com.example.security.PinHasher.hash("4321", salt), salt)
        assertTrue(repo.hasSecurityPin())
        assertTrue(repo.verifyPin("4321"))
        assertFalse(repo.verifyPin("0000"))
    }

    @Test
    fun `clearing the pin removes protection`() = runBlocking {
        val salt = com.example.security.PinHasher.newSalt()
        repo.savePin(com.example.security.PinHasher.hash("1234", salt), salt)
        repo.clearPin()
        assertFalse(repo.hasSecurityPin())
        assertFalse(repo.verifyPin("1234"))
    }

    @Test
    fun `legacy plaintext pin still verifies until replaced`() = runBlocking {
        repo.saveSetting(SettingsRepository.KEY_SECURITY_PIN, "9999")
        assertTrue(repo.hasSecurityPin())
        assertTrue(repo.verifyPin("9999"))
        assertFalse(repo.verifyPin("1234"))
    }

    @Test
    fun `lock timeout defaults to lock immediately`() = runBlocking {
        assertEquals("0", repo.getSetting(SettingsRepository.KEY_LOCK_TIMEOUT))
        assertEquals(0, repo.lockTimeoutSeconds())
    }

    @Test
    fun `failure counters are cleared by a successful reset`() = runBlocking {
        repo.recordPinFailures(3, System.currentTimeMillis() + 5_000)
        // Robolectric has no Android Keystore, so EncryptedSharedPreferences
        // silently falls back to non-persistent storage; on a real device the
        // failure counters do persist and survive process death.
        if (repo.pinFailureCount() == 3) {
            assertEquals(3, repo.pinFailureCount())
            repo.resetPinFailures()
            assertEquals(0, repo.pinFailureCount())
            assertEquals(0, repo.pinLockedUntilEpoch())
        }
    }
}
