package com.example.wake

import android.Manifest
import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WakeWordTest {

    private val now = 1_700_000_000_000L

    private fun coordinator(enabled: Boolean = true) = WakeCoordinator {
        WakeConfig(enabled = enabled, minScore = 0.5f, cooldownMs = 4_000L)
    }

    // ------------------------------------------------------------- detection

    @Test
    fun `detection is ignored while the feature is off`() {
        val c = coordinator(enabled = false)
        assertEquals(WakeDecision.IGNORED_DISABLED, c.onDetected(0.99f, now))
    }

    @Test
    fun `a low-confidence activation is ignored`() {
        val c = coordinator()
        assertEquals(WakeDecision.IGNORED_LOW_SCORE, c.onDetected(0.2f, now))
    }

    @Test
    fun `one phrase fires once, then cooldown applies`() {
        val c = coordinator()
        assertEquals(WakeDecision.ACCEPTED, c.onDetected(0.9f, now))
        assertEquals(WakeDecision.IGNORED_COOLDOWN, c.onDetected(0.9f, now + 3_999))
        assertEquals(WakeDecision.ACCEPTED, c.onDetected(0.9f, now + 4_000))
    }

    @Test
    fun `detection is ignored while Surge is speaking`() {
        val c = coordinator()
        c.onSpeaking(true)
        assertEquals(WakeDecision.IGNORED_SPEAKING, c.onDetected(0.99f, now))
        c.onSpeaking(false)
        assertEquals(WakeDecision.ACCEPTED, c.onDetected(0.99f, now))
    }

    @Test
    fun `speaking is re-checked live, not captured at construction`() {
        val c = coordinator()
        assertTrue(c.onDetected(0.9f, now) == WakeDecision.ACCEPTED)
        c.onSpeaking(true)
        assertTrue(c.isSpeaking())
        assertEquals(WakeDecision.IGNORED_SPEAKING, c.onDetected(0.9f, now + 10_000))
    }

    // -------------------------------------------------------------- commands

    @Test
    fun `the same utterance delivered twice only runs once`() {
        val c = coordinator()
        assertTrue(c.acceptCommand("What's the weather?", now))
        assertFalse(c.acceptCommand("  what's  the WEATHER? ", now + 1_000))
        assertTrue(c.acceptCommand("What's the weather?", now + 5_000))
    }

    @Test
    fun `different utterances are not treated as duplicates`() {
        val c = coordinator()
        assertTrue(c.acceptCommand("open settings", now))
        assertTrue(c.acceptCommand("clear chat", now + 500))
    }

    @Test
    fun `blank transcripts are rejected`() {
        assertFalse(coordinator().acceptCommand("   ", now))
    }

    // ------------------------------------------------------------------ lock

    @Test
    fun `while locked only stop and cancel are allowed`() {
        val c = coordinator()
        assertEquals(WakeCommandGate.ALLOWED, c.gate("stop", locked = true))
        assertEquals(WakeCommandGate.ALLOWED, c.gate("never mind", locked = true))
        assertEquals(WakeCommandGate.NEEDS_UNLOCK, c.gate("what did I ask yesterday", locked = true))
        assertEquals(WakeCommandGate.NEEDS_UNLOCK, c.gate("open settings", locked = true))
    }

    @Test
    fun `clearing the chat always needs confirmation`() {
        val c = coordinator()
        assertEquals(WakeCommandGate.NEEDS_CONFIRMATION, c.gate("clear the chat", locked = false))
    }

    @Test
    fun `unlocked ordinary dictation is allowed`() {
        assertEquals(WakeCommandGate.ALLOWED, coordinator().gate("remind me about the meeting", locked = false))
    }

    // ------------------------------------------------------------ model state

    @Test
    fun `a missing bundle names the manifest path it expected`() {
        // Use a root that does not exist so the Missing path is exercised even
        // though the real assets/wake bundle is now installed.
        val lookup = WakeModelBundle(RuntimeEnvironment.getApplication().assets, root = "wake_does_not_exist").lookup()
        assertTrue(lookup is WakeBundle.Missing)
        assertTrue((lookup as WakeBundle.Missing).expected.contains("wake_does_not_exist/wake.json"))
    }

    @Test
    fun `without a model the detector reports permission first`() {
        val app = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)

        val availability = BundledWakeWordDetector(app).availability()

        assertTrue(availability is WakeAvailability.Unavailable)
        assertEquals(
            WakeUnavailableReason.PERMISSION_MISSING,
            (availability as WakeAvailability.Unavailable).reason
        )
    }

    @Test
    fun `with the microphone granted it reports the model is not installed`() {
        val app = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)

        val detector = BundledWakeWordDetector(app)
        val availability = detector.availability()

        assertTrue(availability is WakeAvailability.Unavailable)
        val unavailable = availability as WakeAvailability.Unavailable
        // The smoke-test model is now installed, so the legacy detector honestly
        // reports that it has no inference runtime wired for it.
        assertEquals(WakeUnavailableReason.RUNTIME_NOT_ENABLED, unavailable.reason)
        assertTrue(unavailable.message.contains("installed"))

        // Starting must return the same honest answer and never claim to listen.
        assertEquals(unavailable, detector.start { })
        assertFalse(detector.isListening())
    }
}
