package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Proves the model-input token cap can never truncate spoken content:
 * [KokoroTtsEngine.splitForTokenBudget] must cut only at word boundaries,
 * keep every word exactly once in order, and produce pieces that all fit
 * under the model's 510-token input (with margin).
 */
class TokenLimitSplitterTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun load() {
            TestG2P.ensureLoaded()
        }
    }

    private fun tokensOf(normalized: String): Int {
        val phones = KokoroPhonemizer.phonemize(normalized)
        if (phones.isBlank()) return 0
        return KokoroTokenizer.encode(phones).second
    }

    @Test
    fun shortTextIsLeftAsOnePiece() {
        val t = "Hello, this is a normal reply that fits easily."
        val pieces = KokoroTtsEngine.splitForTokenBudget(t)
        assertEquals(listOf(t), pieces)
        assertTrue(tokensOf(t) < 460)
    }

    @Test
    fun longTextSplitsWithoutDroppingOrReshufflingAnyWord() {
        val sentence = "The quick brown fox jumps over the lazy dog and keeps running through the meadow. "
        // 90 sentences -> well over the 510-token model input if synthesized whole.
        val text = (1..90).joinToString("") { sentence }.trim()
        val origWords = text.split(Regex("\\s+"))
        // 90 sentences must genuinely overflow the model's ~510-token input: the raw
// IPA stream has far more phones than the cap, and the tokenizer must report
// exactly the cap (509/510) instead of the true count - that is the truncation
// the splitter exists to prevent.
        val phonesProbe = KokoroPhonemizer.phonemize(text)
        val contentPhones = phonesProbe.count { !it.isWhitespace() }
        assertTrue(
            "test must really overflow but only $contentPhones phones for ${text.length} chars, ${origWords.size} words",
            contentPhones > KokoroTokenizer.MAX_TOKENS
        )
        val fullTokens = KokoroTokenizer.encode(phonesProbe).second
        assertTrue(
            "tokenizer must hit its cap on the oversized stream, but reported $fullTokens",
            fullTokens >= KokoroTokenizer.MAX_TOKENS - 1
        )

        val pieces = KokoroTtsEngine.splitForTokenBudget(text, 460)
        assertTrue("expected the over-long text to be split", pieces.size > 1)

        var totalCarried = 0
        for ((i, p) in pieces.withIndex()) {
            val tk = tokensOf(p)
            assertTrue("piece #$i exceeds cap ($tk)", tk < 460)
            totalCarried += tk
        }

        // Word-level identity: every word of the input remains, in order.
        val pieceWords = pieces.map { it.split(Regex("\\s+")) }.flatten()
        assertEquals("words lost or reordered", origWords, pieceWords)

        // Never a split in the middle of a word.
        for (p in pieces) {
            assertTrue("piece starts mid-word: '$p'", p.isBlank() || p.first() == p.trim().first())
            assertTrue("piece ends mid-word: '$p'", p.isBlank() || p.last() == p.trim().last() || p.trim().last() == '.')
        }
    }

    @Test
    fun splitterNeverLosesCharsEvenAtHugeSizes() {
        val word = "abcdefghijklmnopqrstuvwxyz"
        val text = (1..400).joinToString(" ") { word }
        val pieces = KokoroTtsEngine.splitForTokenBudget(text, 460)
        val joinedNonWs = pieces.joinToString(" ").count { !it.isWhitespace() }
        val inputNonWs = text.count { !it.isWhitespace() }
        assertEquals("content dropped at huge size", inputNonWs.toLong(), joinedNonWs.toLong())
        for (p in pieces) assertTrue(tokensOf(p) < 460)
    }
}