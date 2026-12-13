package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Tests for the G2P stage: the controlled [PronunciationLexicon] must be
 * consulted first, every lexicon entry must survive tokenization without a
 * single dropped phoneme, and the dictionary + letter-to-sound fallback must
 * never flatten unknown words to a chain of schwas (the regression that made
 * long pronunciations sound wrong).
 */
class KokoroPhonemizerTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun loadLexicon() {
            TestG2P.ensureLoaded()
        }
    }

    @Test
    fun `lexicon is consulted with case-insensitive lookup`() {
        assertEquals("sˈɚʤ", PronunciationLexicon.lookup("SURGE"))
        assertEquals("sˈɚʤ", PronunciationLexicon.lookup("surge"))
    }

    @Test
    fun `lexicon wins over the fallback`() {
        // "github" is not a dictionary word; only the lexicon knows it.
        val out = KokoroPhonemizer.phonemize("github")
        assertTrue("expected ɡ in $out", out.contains("ɡ"))
        assertTrue(out.contains("h"))
    }

    @Test
    fun `lexicon entries survive tokenization without dropped phonemes`() {
        for ((word, entry) in PronunciationLexicon.entries) {
            val (_, _, skipped) = KokoroTokenizer.encodeWithStats(entry)
            assertEquals(
                "lexicon entry '$word' loses phonemes: '$entry'",
                0, skipped
            )
            val (ids, count) = KokoroTokenizer.encode(entry)
            assertEquals("letters of '$word' must tokenize ($count vs ${entry.length})", entry.length, count)
            assertTrue("pad frame missing for '$word'", ids.size == entry.length + 2)
        }
    }

    @Test
    fun `fallback never flattens every vowel to schwa`() {
        val out = KokoroPhonemizer.phonemize("banana")
        assertTrue("expected a real vowel in $out", out.contains("æ"))
        assertFalse("fallback produced schwa-only stream: $out", out.removePrefix("b").all { it == 'ə' })
    }

    @Test
    fun `dictionary words phonemize to encodable streams`() {
        val words = listOf("hello", "world", "surge", "assistant", "banana", "github", "okay")
        for (w in words) {
            val phones = KokoroPhonemizer.phonemize(w)
            val (ids, count, skipped) = KokoroTokenizer.encodeWithStats(phones)
            assertEquals("glyphs dropped for '$w': '$phones'", 0, skipped)
            assertTrue("expect real tokens for '$w'", count > 0)
            assertEquals("ids must be framed by pads for '$w'", ids.size, count + 2)
        }
    }

    @Test
    fun `phones use only american ipa glyphs from the vocab`() {
        // r-coloring of NURSE is ɚ, AZ is ɑ, long vowels keep ː
        assertEquals("sˈɚʤ", KokoroPhonemizer.phonemize("surge"))
        assertEquals("wˈɚld", KokoroPhonemizer.phonemize("world"))
        assertEquals("fˈɑks", KokoroPhonemizer.phonemize("fox"))
        assertEquals("bˈɔːɹn", KokoroPhonemizer.phonemize("born"))
    }

    @Test
    fun `phonemize glues punctuation and drops unknown symbols`() {
        assertTrue(KokoroPhonemizer.phonemize("Hi there.").endsWith("."))
        assertTrue(KokoroPhonemizer.phonemize("Hi? There!").contains("?"))
        assertTrue(KokoroPhonemizer.phonemize("Hi there!").contains("!"))
        assertFalse(KokoroPhonemizer.phonemize("Hi there\u00a75").contains("$"))
        assertFalse(KokoroPhonemizer.phonemize("a<b>c").contains("<"))
        assertFalse(KokoroPhonemizer.phonemize("a<b>c").contains(">"))
    }
}