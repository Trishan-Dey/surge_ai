package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Unit tests for the pure, Android-free voice helpers that power the local
 * Kokoro TTS: chunking behavior, curated voice catalog, and phoneme
 * tokenization. Protects the response-splitting + selection logic that the
 * rest of the voice system builds on.
 */
class VoiceCoreTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun loadLexicon() {
            TestG2P.ensureLoaded()
        }
    }

    // --- VoiceChunker ---

    @Test
    fun `short text is a single chunk`() {
        val chunks = VoiceChunker.chunk("Hello there.", 100)
        assertEquals(listOf("Hello there."), chunks)
    }

    @Test
    fun `long text splits on sentence boundary`() {
        val text = "First sentence here. Second sentence here. Third sentence here."
        val chunks = VoiceChunker.chunk(text, 40)
        assertTrue(chunks.size > 1)
        // Every chunk (except possibly the first) stays within the cap.
        assertTrue(chunks.all { it.length <= 40 })
    }

    @Test
    fun `blank text yields no chunks`() {
        assertTrue(VoiceChunker.chunk("   ").isEmpty())
    }

    @Test
    fun `chunks preserve ordering and content`() {
        val text = "a. b. c. d. e. f. g. h. i. j. k. l."
        val chunks = VoiceChunker.chunk(text, 10)
        assertEquals(text.replace(" ", ""), chunks.joinToString("").replace(" ", ""))
    }

    // --- SurgeVoices ---

    @Test
    fun `default voice is the neural Ryan voice`() {
        assertEquals("RYAN", SurgeVoices.DEFAULT.id)
        assertEquals("en-GB-RyanNeural", SurgeVoices.DEFAULT.neuralVoiceId)
        // Ryan still names a Kokoro voice so an offline device can speak with
        // a local approximation of the same selection.
        assertEquals("am_fenrir", SurgeVoices.DEFAULT.kokoroVoice)
    }

    @Test
    fun `catalog exposes five neural and one on-device voice`() {
        assertEquals(6, SurgeVoices.ALL.size)
        assertEquals(
            listOf("RYAN", "THOMAS", "GUY", "CHRISTOPHER", "EMILY"),
            SurgeVoices.NEURAL.map { it.id }
        )
        // Nova/Atlas/Luna/Pulse were removed in 2.00, leaving the single
        // offline "Surge" voice.
        assertEquals(listOf("SURGE"), SurgeVoices.LOCAL.map { it.id })
        assertEquals(SurgeVoices.NEURAL + SurgeVoices.LOCAL, SurgeVoices.ALL)
    }

    @Test
    fun `unknown voice id falls back to the default voice`() {
        assertEquals(SurgeVoices.DEFAULT, SurgeVoices.byId("Default"))
        assertEquals(SurgeVoices.DEFAULT, SurgeVoices.byId("Female"))
        assertEquals(SurgeVoices.DEFAULT, SurgeVoices.byId("nonsense"))
    }

    @Test
    fun `on-device voices map to distinct kokoro voices`() {
        val kokoroIds = SurgeVoices.LOCAL.map { it.kokoroVoice }
        assertEquals(kokoroIds.size, kokoroIds.toSet().size)
    }

    // --- KokoroTokenizer ---

    @Test
    fun `tokenize frames phonemes with pad at both ends and no eos`() {
        val phonemes = KokoroPhonemizer.phonemize("hello")
        val (ids, count) = KokoroTokenizer.encode(phonemes)
        assertEquals(KokoroTokenizer.PAD_ID, ids.first())
        assertEquals(KokoroTokenizer.PAD_ID, ids.last())
        assertTrue("expected >2 ids, got $ids", ids.size >= 3)
        assertEquals(ids.size - 2, count)
    }

    @Test
    fun `token_count equals number of real phoneme tokens`() {
        val (_, count1) = KokoroTokenizer.encode(KokoroPhonemizer.phonemize("hello"))
        val (_, count2) = KokoroTokenizer.encode(KokoroPhonemizer.phonemize("hello there"))
        assertTrue(count2 > count1)
    }

    @Test
    fun `sequence never exceeds model context of 512`() {
        val longText = List(60) { "hello world this is a test sentence." }.joinToString(" ")
        val (ids, _) = KokoroTokenizer.encode(KokoroPhonemizer.phonemize(longText))
        assertTrue(ids.size <= KokoroTokenizer.MAX_SEQ)
    }

    @Test
    fun `tokenize blank input is safe`() {
        val (ids, count) = KokoroTokenizer.encode("")
        assertTrue(ids.size >= 2)
        assertEquals(0, count)
    }

    // --- KokoroPhonemizer ---

    @Test
    fun `phonemizer handles dictionary words`() {
        val out = KokoroPhonemizer.phonemize("hello there")
        assertTrue(out.isNotBlank())
    }

    @Test
    fun `phonemizer keeps word boundary punctuation as model tokens`() {
        val out = KokoroPhonemizer.phonemize("Hello, world!")
        // Punctuation is part of the phone stream (vocab ids 3 / 5), glued to
        // the preceding word with no space, exactly like the reference tokens:
        // həlˈoʊ, wˈɚld!
        assertTrue("expected ',' in $out", out.contains(","))
        assertTrue("expected '!' in $out", out.contains('!'))
        assertTrue("expected comma glued after word run in $out", out.contains("ʊ,"))
        assertTrue("expected exclamation glued after word run in $out", out.contains("ld!"))
        assertEquals("həlˈoʊ,", out.substringBefore(" "))
    }
}
