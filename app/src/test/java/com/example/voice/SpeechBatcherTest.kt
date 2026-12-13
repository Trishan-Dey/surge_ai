package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Tests for [SpeechBatcher] - the single chunking authority.
 *
 * Invariants checked on a real multi-sentence reply:
 *  1. units arrive strictly in input order (word-level reconstruction == feed);
 *  2. concat(units) covers 100% of the fed text (missing chars == 0);
 *  3. multiple short sentences are BATCHED into few units (so the period pause
 *     is the model's own, not a per-sentence chunk artefact);
 *  4. no unit is ever cut mid-word or by "." alone (ver "5.6", URLs);
 *  5. the first complete sentence is emitted immediately (TTFA).
 */
class SpeechBatcherTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun load() {
            TestG2P.ensureLoaded()
        }
    }

    /** Run the batcher exactly like the streaming caller does. */
    private fun run(finalText: String, feeds: List<String>): List<String> {
        val b = SpeechBatcher()
        val out = mutableListOf<String>()
        for (f in feeds) out += b.push(f)
        out += b.finish(finalText)
        return out.filter { it.isNotBlank() }
    }

    private fun nonWs(s: String): Long = s.count { !it.isWhitespace() }.toLong()

    private fun assertInvariant(finalText: String, units: List<String>) {
        val fed = nonWs(finalText)
        val chunked = units.sumOf { nonWs(it) }
        assertEquals("missing chars (content dropped)", 0L, fed - chunked)
        // order: words across units must equal words in the input
        val origWords = finalText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val unitWords = units.joinToString(" ").trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        assertEquals("word order changed", origWords, unitWords)
    }

    @Test
    fun streamedReplyKeepsAllContentInOrder() {
        val text = "Hello. This is Surge.AI. I can help you with coding, mathematics, " +
            "science, and general questions. If you give me a problem, I will work through " +
            "it step by step and explain the answer clearly. Great, let us begin."
        // Feed like an AI token stream: whole, growing prefixes ending at the full text.
        val feeds = mutableListOf<String>()
        var acc = ""
        for (chunk in text.chunked(23)) {
            acc += chunk
            feeds.add(acc)
        }
        val units = run(text, feeds)
        assertTrue(units.isNotEmpty())
        assertInvariant(text, units)
    }

    @Test
    fun shortSentencesAreBatchedNotPerSentence() {
        val text = "A. B. C. D. E. F. G. H. I. J. K. L. M. N. O. P. Q. R. S. T."
        val sentences = text.split(Regex("(?<=\\.)\\s+"))
        val units = run(text, listOf(text))
        assertTrue("expected far fewer units than sentences", units.size < sentences.size)
        assertInvariant(text, units)
    }

    @Test
    fun firstSentenceEmitsImmediatelyForStreaming() {
        val b = SpeechBatcher()
        // First push already contains a complete sentence -> must be emitted at once.
        assertEquals(listOf("Hello."), b.push("Hello. still typing"))
        val units = b.finish("Hello. still typing and now the rest. Done.")
        assertEquals(listOf("still typing and now the rest. Done."), units)
    }

    @Test
    fun stalePendingFlushesEvenWithoutNewSentence() {
        val b = SpeechBatcher(flushAfterMs = 100)
        val t0 = 1_000L
        // "Hello." is tiny, so it joins the next sentence ("World.") and the
        // pair is emitted immediately; "More words here now." is held pending.
        assertEquals(listOf("Hello. World."), b.push("Hello. World. More words here now.", nowMs = t0))
        // Time passes past the hold window with no new complete sentence:
        // the held complete sentence must be spoken rather than waiting for
        // the token target (or for finish).
        val stale = b.push("Hello. World. More words here now. still typing", nowMs = t0 + 500)
        assertEquals("held sentence was not flushed on a stale push", listOf("More words here now."), stale)
        // The still-unfinished fragment survives until finish - never dropped.
        val finished = b.finish("Hello. World. More words here now. still typing")
        assertTrue("unfinished tail dropped", finished.joinToString(" ").contains("still typing"))
    }

    @Test
    fun decimalsAndUrlsAreNotSplitAtPeriod() {
        val text = "Use version 5.6 of the app at https://example.com today. Then try 3.14."
        val units = run(text, listOf(text))
        // Only the real sentence ends may be boundaries: the unit text must
        // still contain "5.6" and "https://example.com" intact.
        val joined = units.joinToString(" ")
        assertTrue("5.6 broken apart", joined.contains("5.6") || joined.contains("5.6."))
        assertTrue(joined.contains("example.com"))
        assertInvariant(text, units)
    }

    @Test
    fun nonSentenceTailIsStillSpokenNothingDropped() {
        val text = "Hello. my name is SurgeAI and I am still"
        val units = run(text, feeds = listOf("Hello. my", "Hello. my name is ", "Hello. my name is SurgeAI and I am still"))
        val joined = units.joinToString(" ")
        assertTrue("tail missing", joined.contains("still"))
        assertInvariant(text, units)
    }

    @Test
    fun overLongSingleSentenceSurvivesUntruncated() {
        // A run-on sentence far beyond any char cap: it must come back as ONE
        // unit covering the full text (the token splitter handles the cap).
        val long = (1..80).joinToString(" ") { "word$it" } + "."
        val feeds = listOf(long)
        val units = run(long + " More.", feeds)
        assertTrue(units.isNotEmpty())
        assertInvariant(long + " More.", units)
    }

    @Test
    fun emptyInputProducesNothing() {
        val b = SpeechBatcher()
        assertEquals(emptyList<String>(), b.push(""))
        assertEquals(emptyList<String>(), b.finish(""))
    }
}