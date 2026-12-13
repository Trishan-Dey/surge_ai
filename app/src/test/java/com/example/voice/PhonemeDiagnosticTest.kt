package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Phoneme diagnostic mode for the four stabilization test sentences.
 * Runs the full text->phoneme->token pipeline on device-free JVM so any
 * G2P regression (blank stream, dropped phones, unencodable symbols) is
 * caught in CI before real inference.
 */
class PhonemeDiagnosticTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun loadLexicon() {
            TestG2P.ensureLoaded()
        }
    }

    private val diagnosticSentences = listOf(
        "Hello, how are you today?",
        "Surge AI is an artificial intelligence assistant.",
        "The temperature is 25 degrees Celsius.",
        "I bought 12 books for ₹500."
    )

    @Test
    fun `rupee sentence normalizes to spoken English`() {
        val text = TtsNormalizer.normalize("I bought 12 books for ₹500.")
        assertTrue("expected 'twelve' in: $text", text.contains("twelve"))
        assertTrue("expected currency expansion in: $text", text.contains("rupees"))
        assertFalse("expected ₹ expanded in: $text", text.contains("₹"))
    }

    @Test
    fun `all diagnostic sentences normalize to encodable phoneme streams`() {
        for (raw in diagnosticSentences) {
            val normalized = TtsNormalizer.normalize(raw)
            val phones = KokoroPhonemizer.phonemize(normalized)
            assertFalse("blank phoneme stream for: $raw", phones.isBlank())
            val (ids, count, skipped) = KokoroTokenizer.encodeWithStats(phones)
            assertEquals("unencodable glyph dropped for: '$raw' phones='$phones'", 0, skipped)
            assertTrue("expected content tokens for: '$raw'", count > 0)
            assertEquals("pad frame missing for: '$raw'", ids.size, count + 2)
        }
    }

    @Test
    fun `stress marks precede stressed vowels and punctuation glues to words`() {
        val hello = KokoroPhonemizer.phonemize("Hello, how are you today?")
        // reference form: həlˈoʊ, hˈaʊ ɚ ju tədˈeɪ?  (stress before vowel, '?' glued)
        assertTrue("expected stressed 'o' in: $hello", hello.contains("lˈoʊ"))
        assertTrue("expected glued '?' in: $hello", hello.endsWith("?"))
        assertTrue("expected reduction 'ɚ' for 'are' in: $hello", hello.contains(" ɚ "))
    }

    @Test
    fun `known words in diagnostic set hit the lexicon`() {
        assertEquals("sˈɚʤ", PronunciationLexicon.lookup("surge"))
        assertEquals("sˈɛlsiːəs", PronunciationLexicon.lookup("celsius"))
        assertTrue(KokoroPhonemizer.phonemize("Surge AI").contains("ʤ"))
        val celsiusPhones = KokoroPhonemizer.phonemize("twenty five degrees celsius")
        assertTrue(celsiusPhones.contains("ɛ"))
        assertTrue(celsiusPhones.contains("l"))
    }
}