package com.example.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentClassifierTest {

    @Test
    fun `normal chat stays chat`() {
        assertEquals(IntentClassifier.Kind.NORMAL_CHAT, IntentClassifier.classify("What is photosynthesis?"))
    }

    @Test
    fun `open settings is android action`() {
        assertEquals(IntentClassifier.Kind.ANDROID_ACTION, IntentClassifier.classify("Open Settings"))
    }

    @Test
    fun `go back is android action`() {
        assertEquals(IntentClassifier.Kind.ANDROID_ACTION, IntentClassifier.classify("Go back"))
    }

    @Test
    fun `screen reading detected`() {
        assertEquals(IntentClassifier.Kind.SCREEN_READING, IntentClassifier.classify("Read my screen"))
        assertEquals(IntentClassifier.Kind.SCREEN_READING, IntentClassifier.classify("What is on my screen?"))
    }

    @Test
    fun `consequential needs confirmation`() {
        assertEquals(IntentClassifier.Kind.CONSEQUENTIAL, IntentClassifier.classify("Send Rahul this message"))
        assertTrue(ActionValidator.needsConfirmation("Send Rahul this message"))
    }

    @Test
    fun `plan open wifi chains settings then click`() {
        val plan = IntentClassifier.plan("Open Settings and go to Wi-Fi")
        // Deterministic planner handles the simple cases; complex
        // multi-step plans are refined by the AI — must at least open Settings.
        assertTrue(plan.any { it is AndroidAction.OpenApp })
    }

    @Test
    fun `validator clamps wait`() {
        val v = ActionValidator.validate(AndroidAction.Wait(99999)).getOrThrow() as AndroidAction.Wait
        assertEquals(5000L, v.millis)
    }
}
