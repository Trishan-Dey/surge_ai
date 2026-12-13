package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The voice path strips the wake phrase before routing the command, so
 * "Hey Surge, open YouTube" must become "open YouTube" instead of being
 * treated as an ordinary sentence that contains the product name.
 */
class SurgeWakeExtractorTest {

    @Test
    fun extractsCommandAfterWakePhrase() {
        assertEquals(
            "open YouTube",
            SurgeWakeExtractor.commandFrom("Hey Surge, open YouTube")
        )
    }

    @Test
    fun toleratesSpeechRecognitionSpacingAndPunctuation() {
        assertEquals(
            "set a timer for 5 minutes",
            SurgeWakeExtractor.commandFrom("hey, surge! set a timer for 5 minutes")
        )
    }

    @Test
    fun bareWakePhraseHasEmptyCommand() {
        assertEquals("", SurgeWakeExtractor.commandFrom("Hey Surge"))
    }

    @Test
    fun ordinarySpeechHasNoWakePhrase() {
        assertNull(SurgeWakeExtractor.commandFrom("what's on my calendar"))
    }

    @Test
    fun resultEnumStillMatchesTheCommandShape() {
        assertEquals(WakeExtractResult.COMMAND, SurgeWakeExtractor.extract("hey surge open settings"))
        assertEquals(WakeExtractResult.WOKE_ONLY, SurgeWakeExtractor.extract("hey surge"))
        assertEquals(WakeExtractResult.NONE, SurgeWakeExtractor.extract("hello there"))
        assertTrue(SurgeWakeExtractor.commandFrom("hey surge open settings")!!.isNotBlank())
    }
}
