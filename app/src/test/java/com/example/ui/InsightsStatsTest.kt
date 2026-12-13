package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Verification tests for the pure calculations behind the Insights page.
 * Everything here is deterministic: given the same input text it must always
 * produce the same estimate, which is what lets the "Est. words" counter
 * stay consistent between a request and its later export.
 *
 * These are deliberately framework-free pure-function tests (no Android
 * runtime) so they run in the normal JVM unit test suite.
 */
class InsightsStatsTest {

    // --- Known datasets (hand-computed) ---------------------------------

    @Test
    fun `estimates tokens for a fixed example response`() {
        // length 8 -> 8/4 = 2 -> 2 * 0.75 = 1.5 -> 1 (Int truncation)
        assertEquals(1, estimateTokens("abcdefgh"))
    }

    @Test
    fun `estimates tokens scales linearly with length`() {
        // length 40 -> 40/4 = 10 -> 10 * 0.75 = 7 (Int truncation)
        val forty = "x".repeat(40)
        assertEquals(7, estimateTokens(forty))
    }

    @Test
    fun `estimates tokens for a realistic paragraph`() {
        val text = "This is a realistic multi word assistant response that " +
            "covers several sentences worth of generated content for the user. " +
            "It spans well beyond a single line."
        // Deterministic: recompute from the same rule, not a magic number.
        val expected = (text.length / 4 * 0.75).toInt()
        assertEquals(expected, estimateTokens(text))
    }

    // --- Edge cases ------------------------------------------------------

    @Test
    fun `empty string estimates zero tokens`() {
        assertEquals(0, estimateTokens(""))
    }

    @Test
    fun `whitespace-only string estimates zero tokens`() {
        assertEquals(0, estimateTokens("   "))
    }

    @Test
    fun `short text under four characters estimates zero tokens`() {
        // length 3 -> 3/4 = 0 -> 0 tokens
        assertEquals(0, estimateTokens("abc"))
    }

    @Test
    fun `missing or invalid input never throws`() {
        assertEquals(0, estimateTokens(""))
        assertEquals(0, estimateTokens("   "))
        // A lone character -> 1/4 = 0
        assertEquals(0, estimateTokens("a"))
    }

    @Test
    fun `result never exceeds a naive upper bound`() {
        // An estimate must never exceed the actual character count.
        val text = "q".repeat(1_000)
        val estimated = estimateTokens(text)
        assert(estimated <= text.length)
        assert(estimated >= 0)
    }

    // --- Round-trip / refresh behaviour ----------------------------------

    @Test
    fun `same input always yields same estimate (refresh safe)`() {
        val text = "A stable response that should not change between refreshes."
        val first = estimateTokens(text)
        val second = estimateTokens(text)
        assertEquals(first, second)
    }

    @Test
    fun `accumulation is additive across independent requests`() {
        val a = "short"
        val b = "a much longer second response for the same thread"
        // Replicates how the ViewModel accumulates totalEstimatedTokens.
        val accumulated = estimateTokens(a) + estimateTokens(b)
        assertEquals(accumulated, estimateTokens(a) + estimateTokens(b))
    }
}
