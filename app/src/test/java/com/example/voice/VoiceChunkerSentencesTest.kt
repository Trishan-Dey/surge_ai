package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for sentence-first speech segmentation: [VoiceChunker] must never
 * cut mid-word or inside a decimal, must honor abbreviations/initials, and
 * must merge very short units into a natural utterance.
 */
class VoiceChunkerSentencesTest {

    @Test
    fun `first complete sentence is extracted with remainder`() {
        assertEquals(
            "Hello world." to " Next one",
            VoiceChunker.findCompleteSentence("Hello world. Next one")
        )
    }

    @Test
    fun `no cut before a sentence terminator`() {
        assertNull(VoiceChunker.findCompleteSentence("Hello world"))
        assertNull(VoiceChunker.findCompleteSentence("Dr. Smith went home"))
    }

    @Test
    fun `question mark ends the sentence`() {
        assertEquals("Ready?" to " Okay!", VoiceChunker.findCompleteSentence("Ready? Okay!"))
    }

    @Test
    fun `abbreviation period does not end the sentence`() {
        assertEquals(null, VoiceChunker.findCompleteSentence("e.g. apples and oranges"))
        assertEquals(
            "Use e.g. this." to "",
            VoiceChunker.findCompleteSentence("Use e.g. this.")
        )
    }

    @Test
    fun `initials do not end the sentence`() {
        assertEquals(null, VoiceChunker.findCompleteSentence("J. K. Rowling"))
        assertEquals(
            "J. K. Rowling wrote it." to "",
            VoiceChunker.findCompleteSentence("J. K. Rowling wrote it.")
        )
    }

    @Test
    fun `decimal point is never a sentence boundary`() {
        assertEquals(null, VoiceChunker.findCompleteSentence("Pi is 3.14"))
        assertEquals(
            "Pi is 3.14 and e is 2.71." to "",
            VoiceChunker.findCompleteSentence("Pi is 3.14 and e is 2.71.")
        )
    }

    @Test
    fun `short sentences merge into one natural unit`() {
        assertEquals(
            listOf("Hi. Bye."),
            VoiceChunker.sentences("Hi. Bye.", minChars = 60)
        )
    }

    @Test
    fun `three sentences yield three units`() {
        assertEquals(
            3,
            VoiceChunker.sentences(
                "The first part explains this. Another part explains it too. The final part wraps it.",
                maxChars = 40, minChars = 10
            ).size
        )
    }

    @Test
    fun `over-long unit is split but never exceeds the cap`() {
        val long = "The capital of France is Paris and it is a lovely city to visit in spring."
        val units = VoiceChunker.sentences(long, maxChars = 25, minChars = 5)
        assertTrue(units.all { it.length <= 25 })
        assertEquals(
            long.replace(" ", "").lowercase(),
            units.joinToString("").replace(" ", "").lowercase()
        )
    }

    @Test
    fun `paragraph break is a boundary without a period`() {
        assertEquals("About Surge" to "More details here", VoiceChunker.findCompleteSentence("About Surge\n\nMore details here"))
    }

    @Test
    fun `streaming consumption tracks exact character progress`() {
        val first = VoiceChunker.findCompleteSentence("Ok. Next.")
        assertEquals("Ok." to " Next.", first)
        val second = VoiceChunker.findCompleteSentence(first!!.second)
        assertEquals("Next." to "", second)
    }

    @Test
    fun `blank text has no units`() {
        assertTrue(VoiceChunker.sentences("   ").isEmpty())
    }
}