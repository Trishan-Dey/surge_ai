package com.example.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Language/script routing for the TTS pipeline: English text (or anything
 * without conflicting signals) stays on Kokoro; non-Latin scripts and short
 * foreign-language phrases route away from the English phonemizer.
 */
class TextLanguageTest {

    @Test
    fun `plain english is english`() {
        assertTrue(TextLanguage.looksEnglish("How are you doing today?"))
        assertTrue(TextLanguage.looksEnglish("The quick brown fox jumps over the lazy dog"))
    }

    @Test
    fun `non latin scripts route away`() {
        assertFalse(TextLanguage.looksEnglish("\u092E\u0948\u0902 \u0920\u0940\u0915 \u0939\u0942\u0902"))
        assertFalse(TextLanguage.looksEnglish("\u4F60\u597D\u4E16\u754C"))
    }

    @Test
    fun `short french phrase routes away from the english pipeline`() {
        assertFalse(TextLanguage.looksEnglish("Je ne sais pas"))
    }

    @Test
    fun `short technical english stays on kokoro`() {
        assertTrue(TextLanguage.looksEnglish("Quantum chromodynamics cluster"))
        assertTrue(TextLanguage.looksEnglish("Long short term memory network"))
    }

    @Test
    fun `bare numbers are treated as english`() {
        assertTrue(TextLanguage.looksEnglish("2026"))
    }

    @Test
    fun `bilingual text with strong foreign script routes away`() {
        assertFalse(TextLanguage.looksEnglish("Hello \u092E\u0948\u0902 \u0905\u091A\u094D\u091B\u093E \u0939\u0942\u0902 world"))
    }
}