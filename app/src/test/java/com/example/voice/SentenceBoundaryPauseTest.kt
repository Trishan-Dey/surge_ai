package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sentence-boundary pause regression tests.
 *
 * The excessively long pause after "." was caused by the app rebuilding a
 * fresh static AudioTrack on every chunk boundary - stacking a device-level
 * gap on top of Kokoro's own period pause. This suite pins the downstream
 * TEXT pipeline so it keeps doing the right things on the boundary side:
 *
 *  - punctuation is never removed (Kokoro's prosody needs the "." token), so
 *    the model produces its short natural pause;
 *  - the normalizer never inflates a period into blank lines / whitespace;
 *  - short sentences stay in one chunk (no doubled pause from splitting);
 *  - paragraphs still split into separate chunks, keeping the paragraph-bound
 *    pause appropriately longer than a sentence boundary.
 */
class SentenceBoundaryPauseTest {

    companion object {
        @JvmStatic
        @org.junit.BeforeClass
        fun loadLexicon() {
            TestG2P.ensureLoaded()
        }
    }

    // --- §4 / §6: normalization never removes or inflates punctuation -------

    @Test
    fun `full stops are preserved for prosody`() {
        val out = TtsNormalizer.normalize("Hello. How are you?")
        assertTrue("expected '.' preserved in: $out", out.contains('.'))
        assertTrue("expected '?' preserved in: $out", out.contains('?'))
    }

    @Test
    fun `punctuation marks keep distinct prosody tokens`() {
        // Every terminal keeps its own glyph in the normalized + phoneme text
        // so the model hears ".", "?", "!" as different pause timings - none
        // may be flattened to a plain space.
        val original = "Hello. How are you? This is a test. It works!"
        val norm = TtsNormalizer.normalize(original)
        for (p in listOf(".", "?", "!")) {
            assertTrue("normalizer dropped '$p': $norm", norm.contains(p))
        }
        // Ordering of the terminal marks is untouched - the 2nd sentence still
        // ends with '?' and the 3rd with '!'.
        assertTrue(norm.indexOf('?') > norm.indexOf('.'))
        assertTrue(norm.lastIndexOf('!') > norm.indexOf('?'))
        // Encodability: punctuation glyphs map to vocab ids, never dropped.
        val phones = KokoroPhonemizer.phonemize(norm)
        val (_, _, skipped) = KokoroTokenizer.encodeWithStats(phones)
        assertEquals(0, skipped)
    }

    @Test
    fun `normalizer never turns a period into blank lines`() {
        val out = TtsNormalizer.normalize("First sentence.\n\nSecond sentence.")
        assertFalse("blank line leaked into spoken text: $out", out.contains("\n\n"))
        assertFalse("double space leaked: $out", out.contains("  "))
        assertTrue(out.contains('.'))
    }

    @Test
    fun `comma period question and exclamation all normalize to spaced text`() {
        val out = TtsNormalizer.normalize("Full stop. Comma, colon: semi; question? bang!")
        // cleanPunctuation collapses whitespace; punctuation survives verbatim.
        assertFalse("dangling whitespace: $out", out.contains("  "))
        for (p in listOf(".", ",", ":", ";", "?", "!")) assertTrue("missing '$p' in $out", out.contains(p))
    }

    // --- §3: short sentences must not be re-split into double-pause chunks ---

    @Test
    fun `short sentence pair stays in one chunk`() {
        val units = VoiceChunker.sentences("Hello. How are you?", VoiceChunker.DEFAULT_MAX_CHARS, 60)
        assertEquals("short sentence pair should be a single chunk", 1, units.size)
        assertEquals("Hello. How are you?", units.single())
    }

    @Test
    fun `chunking preserves the inner period so Kokoro hears a sentence break`() {
        val chunked = VoiceChunker.chunk("This is a test. This is another sentence.", 200)
        assertEquals(1, chunked.size)
        assertTrue(chunked.single().contains('.'))
    }

    // --- §2: the phoneme stream keeps the '.' so the model paces the pause ----

    @Test
    fun `phoneme stream keeps period as a model token`() {
        val phones = KokoroPhonemizer.phonemize("Hello. How are you?")
        val (_, _, skipped) = KokoroTokenizer.encodeWithStats(phones)
        assertEquals("period/question glyphs must be encodable", 0, skipped)
        assertTrue("expected '.' in phoneme stream: $phones", phones.contains('.'))
        assertTrue("expected '?' in phoneme stream: $phones", phones.contains('?'))
    }

    @Test
    fun `phoneme stream for reference test sentences is encodable`() {
        val sentences = listOf(
            "Hello. How are you?",
            "This is Surge.AI. It is an AI assistant.",
            "I can help you with coding. Let me know what you need.",
            "The answer is simple. First, open Settings."
        )
        for (s in sentences) {
            val normalized = TtsNormalizer.normalize(s)
            assertTrue("normalizer emptied: $s", normalized.isNotBlank())
            val phones = KokoroPhonemizer.phonemize(normalized)
            assertTrue("blank phonemes for: $s", phones.isNotBlank())
            val (_, count, skipped) = KokoroTokenizer.encodeWithStats(phones)
            assertEquals("dropped glyphs for '$s': $phones", 0, skipped)
            assertTrue("no content tokens for '$s'", count > 0)
        }
    }

    // --- paragraphs remain separate chunks (longer paragraph pause) ---------

    @Test
    fun `paragraph break still splits into separate chunks`() {
        // A short trailing paragraph is deliberately merged into the previous
        // chunk (only a natural sentence pause is heard - no doubled pause),
        // but a substantive paragraph following a break stays its own audio
        // unit, keeping the paragraph pause longer than an in-chunk sentence.
        val text = "First paragraph of the spoken answer with enough detail here to matter. " +
            "It continues with several more words so that the first unit is clearly not short.\n\n" +
            "Second paragraph with its own substantial content that must remain separate " +
            "so that the paragraph boundary survives as a longer pause."
        val units = VoiceChunker.sentences(text, VoiceChunker.DEFAULT_MAX_CHARS, 60)
        assertTrue("expected at least 2 chunks for a real paragraph break: $units", units.size >= 2)
        assertTrue(units.joinToString(" ").contains("First paragraph"))
        assertTrue(units.joinToString(" ").contains("Second paragraph"))
    }

    @Test
    fun `chunk always prefers the paragraph boundary over a sentence cut`() {
        // takeLargestPrefix breaks on "\n\n" before any ". " - a paragraph
        // boundary is never silently swallowed when the text must be split.
        val text = "Paragraph one has some words to say here.\n\nParagraph two has words too."
        val pieces = VoiceChunker.chunk(text, maxChars = 45)
        assertTrue("expected a paragraph split: $pieces", pieces.size >= 2)
        assertTrue(pieces.first().startsWith("Paragraph one"))
        assertTrue(pieces.last().startsWith("Paragraph two"))
    }
}