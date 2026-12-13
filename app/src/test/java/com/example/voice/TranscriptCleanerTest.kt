package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the pure transcript cleaner that turns raw recognizer output
 * into readable, meaning-preserving text (punctuation, filler removal, spoken
 * corrections, technical vocabulary, context casing, Hinglish preservation).
 */
class TranscriptCleanerTest {

    @Test
    fun `blank input stays blank`() {
        assertEquals("", TranscriptCleaner.clean("   "))
        assertEquals("", TranscriptCleaner.clean(""))
    }

    @Test
    fun `whitespace is collapsed`() {
        assertEquals(
            "What is Kotlin?",
            TranscriptCleaner.clean("  what   is   kotlin  ")
        )
    }

    @Test
    fun `sentence is capitalized and punctuated`() {
        assertEquals("Hello world.", TranscriptCleaner.clean("hello world"))
    }

    @Test
    fun `wh-word becomes question`() {
        assertEquals("What is the weather today?", TranscriptCleaner.clean("what is the weather today"))
        assertEquals("How do coroutines work?", TranscriptCleaner.clean("how do coroutines work"))
    }

    @Test
    fun `existing punctuation is preserved`() {
        assertEquals("Hello world!", TranscriptCleaner.clean("hello world!"))
        assertEquals("No way!", TranscriptCleaner.clean("no way!"))
    }

    @Test
    fun `full sentences are not over-corrected`() {
        assertEquals("Actually I think Kotlin is better.", TranscriptCleaner.clean("actually I think kotlin is better"))
        assertEquals("Wait, here is the link.", TranscriptCleaner.clean("wait, here is the link"))
        assertEquals("Sorry that's not right.", TranscriptCleaner.clean("sorry that's not right"))
        assertEquals("No I don't like coffee.", TranscriptCleaner.clean("no I don't like coffee"))
    }

    @Test
    fun `standalone i is uppercased`() {
        assertEquals("I like Kotlin.", TranscriptCleaner.clean("i like kotlin"))
    }

    @Test
    fun `leading hesitations are removed`() {
        assertEquals("What is Kotlin?", TranscriptCleaner.clean("um what is kotlin"))
        assertEquals("What is Kotlin?", TranscriptCleaner.clean("uh so what is kotlin"))
        assertEquals("What is Kotlin?", TranscriptCleaner.clean("like what is kotlin"))
    }

    @Test
    fun `meaningful like is kept`() {
        assertEquals("I like Kotlin.", TranscriptCleaner.clean("I like kotlin"))
    }

    @Test
    fun `mid-sentence you know is removed`() {
        assertEquals("Kotlin is great.", TranscriptCleaner.clean("kotlin you know is great"))
        assertEquals("Coroutines are powerful.", TranscriptCleaner.clean("coroutines you know what are powerful"))
    }

    @Test
    fun `spoken correction prefixes are dropped`() {
        assertEquals("Python.", TranscriptCleaner.clean("no actually python"))
        assertEquals("Python.", TranscriptCleaner.clean("sorry i mean python"))
        assertEquals("The answer is 5.", TranscriptCleaner.clean("wait no actually the answer is 5"))
        assertEquals("7 PM.", TranscriptCleaner.clean("sorry 7 PM"))
    }

    @Test
    fun `no as a real word is not dropped`() {
        assertEquals("No way.", TranscriptCleaner.clean("no way"))
        assertEquals("No I don't like coffee.", TranscriptCleaner.clean("no I don't like coffee"))
    }

    @Test
    fun `pure filler yields blank`() {
        assertEquals("", TranscriptCleaner.clean("um"))
    }

    @Test
    fun `technical vocabulary is canonicalized`() {
        assertEquals("What is C++ and C#?", TranscriptCleaner.clean("what is c plus plus and c sharp"))
        assertEquals("Use the GitHub API.", TranscriptCleaner.clean("use the github api"))
        assertEquals("What is Jupyter?", TranscriptCleaner.clean("what is jupiter"))
        assertEquals("Running PostgreSQL on Supabase.", TranscriptCleaner.clean("running postgres on supabase"))
        assertEquals("TypeScript everywhere.", TranscriptCleaner.clean("typescript everywhere"))
        assertEquals("ChatGPT improved.", TranscriptCleaner.clean("chat gpt improved"))
    }

    @Test
    fun `context terms restore earlier casing`() {
        val context = TranscriptCleaner.extractContextTerms(listOf("How do I use Kafka with Supabase?"))
        assertEquals(setOf("Kafka", "Supabase"), context)
        assertEquals(
            "How to connect Kafka to Supabase?",
            TranscriptCleaner.clean("how to connect kafka to supabase", context)
        )
    }

    @Test
    fun `context casing ignores stopwords`() {
        val context = TranscriptCleaner.extractContextTerms(listOf("The answer is that it works."))
        assertEquals(emptySet<String>(), context)
    }

    @Test
    fun `numbers and times are preserved`() {
        assertEquals("Remind me at 7 PM.", TranscriptCleaner.clean("remind me at 7 PM"))
        assertEquals("Version 4.5 works.", TranscriptCleaner.clean("version 4.5 works"))
    }

    @Test
    fun `hinglish is preserved not translated`() {
        assertEquals("Mujhe Python ka code chahiye.", TranscriptCleaner.clean("so mujhe python ka code chahiye"))
        assertEquals("Main kal yehi karoonga.", TranscriptCleaner.clean("main kal yehi karoonga"))
    }

    @Test
    fun `devanagari passes through untouched`() {
        assertEquals("मुझे कोड चाहिए", TranscriptCleaner.clean("मुझे कोड चाहिए"))
        assertTrue(TranscriptCleaner.hasDevanagari("मुझे कोड चाहिए"))
    }

    @Test
    fun `model names and proper nouns stay intact`() {
        assertEquals("GPT-4 with Kokoro TTS.", TranscriptCleaner.clean("GPT-4 with Kokoro TTS"))
        assertEquals("Kotlin and Android Studio.", TranscriptCleaner.clean("kotlin and android studio"))
    }
}