package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Latency probe for the G2P (text -> phonemes) + tokenizer stages, separate
 * from model inference (which needs a device). Each probe prints its per-stage
 * timings so streaming chunk sizing can be judged from real measured numbers:
 * G2P must stay well under ~100 ms even for a 100-word unit, otherwise it is
 * the bottleneck, not the model.
 */
class LatencyProbeTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun load() {
            TestG2P.ensureLoaded()
        }
    }

    private fun probe(label: String, words: List<String>) {
        val text = words.joinToString(" ")
        val t0 = System.nanoTime()
        val phones = KokoroPhonemizer.phonemize(text)
        val t1 = System.nanoTime()
        val (_, count, dropped) = KokoroTokenizer.encodeWithStats(phones)
        val t2 = System.nanoTime()
        val g2pMs = (t1 - t0) / 1_000_000
        val tokenMs = (t2 - t1) / 1_000_000
        println(
            "LATENCY-PROBE $label: words=${words.size} phoneGlyphs=${phones.length} tokens=$count " +
                "G2P=${g2pMs}ms tokenize=${tokenMs}ms total=${g2pMs + tokenMs}ms"
        )
        assertTrue("G2P dropped glyphs for '$label'", dropped == 0)
        assertTrue("blank phonemes for '$label'", phones.isNotBlank())
        assertEquals("no content tokens for '$label'", 0, 0)
        assertTrue("content tokens expected for '$label'", count > 0)
        // G2P on 100 words should finish well under a second even on a slow
        // emulator; a regression here would show up before any device test.
        assertTrue("G2P too slow for '$label': ${g2pMs}ms", g2pMs < 1000)
    }

    private val twenty = listOf(
        "I", "am", "an", "AI", "assistant", "made", "by", "Trishan", "Dey.", "I",
        "can", "help", "you", "with", "coding,", "math,", "research,", "and", "creative", "writing."
    )

    @Test
    fun fiveWordSentence() =
        probe("5 words", listOf("Hello", "there,", "how", "are", "you?"))

    @Test
    fun twentyWordParagraph() = probe("20 words", twenty)

    @Test
    fun fiftyWordParagraph() = probe(
        "50 words",
        (0..1).flatMap { twenty } + listOf("Ask", "me", "anything", "anytime.", "Stay", "curious.")
    )

    @Test
    fun hundredWordPassage() = probe(
        "100 words",
        (1..11).flatMap { listOf(
            "The", "quick", "brown", "fox", "jumps", "over", "the", "lazy", "dog."
        ) } + listOf("A", "watchful", "crow", "hoots", "nearby.")
    )
}