package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the TTS text-normalization layer used by Kokoro (full,
 * numbers-to-words) and the platform engine (light cleanup that keeps
 * numerals and symbols intact for Google-class readers).
 */
class TtsNormalizerTest {

    @Test
    fun `numbers become words`() {
        assertEquals(
            "I have three apples and forty-two more",
            TtsNormalizer.normalize("I have 3 apples and 42 more")
        )
    }

    @Test
    fun `ordinals become words`() {
        assertEquals("This is the third best answer", TtsNormalizer.normalize("This is the 3rd best answer"))
    }

    @Test
    fun `iso dates are read with month and year`() {
        assertEquals(
            "On September eighth, twenty twenty-six we leave",
            TtsNormalizer.normalize("On 2026-09-08 we leave")
        )
    }

    @Test
    fun `standalone year is expanded`() {
        assertEquals("The year is two thousand twenty-six", TtsNormalizer.normalize("The year is 2026"))
    }

    @Test
    fun `24h time is read with meridiem`() {
        assertEquals("Meet at two thirty p m sharp", TtsNormalizer.normalize("Meet at 14:30 sharp"))
    }

    @Test
    fun `12h time keeps oh for minutes below ten`() {
        assertEquals("Call at nine oh five a m sharp", TtsNormalizer.normalize("Call at 9:05 am sharp"))
    }

    @Test
    fun `currency is expanded to words`() {
        assertEquals(
            "It costs twelve dollars and fifty cents each",
            TtsNormalizer.normalize("It costs \$12.50 each")
        )
        assertEquals("That is one dollar", TtsNormalizer.normalize("That is \$1"))
    }

    @Test
    fun `units and percent are expanded`() {
        assertEquals(
            "Speed sixty kilometers per hour, twenty-five percent done",
            TtsNormalizer.normalize("Speed 60 km/h, 25% done")
        )
    }

    @Test
    fun `decimal numbers are read digit by digit after point`() {
        assertEquals("Pi is about three point one four for now", TtsNormalizer.normalize("Pi is about 3.14 for now"))
    }

    @Test
    fun `abbreviations are expanded`() {
        assertEquals(
            "doctor Smith arrived, per doctor Jones.",
            TtsNormalizer.normalize("Dr. Smith arrived, per Dr. Jones.")
        )
    }

    @Test
    fun `urls are read domain dot path`() {
        assertEquals("Visit example dot com path now", TtsNormalizer.normalize("Visit https://example.com/path now"))
    }

    @Test
    fun `acronyms are spelled out but known words kept`() {
        assertEquals("The NASA api is great", TtsNormalizer.normalize("The NASA API is great"))
    }

    @Test
    fun `non-lexicon acronyms are still letter-spelled`() {
        assertEquals("The F B I file", TtsNormalizer.normalize("The FBI file"))
    }

    @Test
    fun `emojis become words`() {
        assertEquals("Great thumbs up job!", TtsNormalizer.normalize("Great \uD83D\uDC4D job!"))
    }

    @Test
    fun `markdown formatting is stripped`() {
        assertEquals("Use bold and link inside", TtsNormalizer.normalize("Use *bold* and [link](https://a.com) inside"))
    }

    @Test
    fun `latex fraction becomes words`() {
        assertEquals("So one over two equals fifty percent", TtsNormalizer.normalize("So \\frac{1}{2} equals 50%"))
    }

    @Test
    fun `system tts path keeps numerals and currency`() {
        assertEquals(
            "Cost: \$12.50 and 25% off at x dot io app",
            TtsNormalizer.cleanForSystemTts("Cost: \$12.50 and 25% off at https://x.io/app")
        )
    }

    @Test
    fun `normalizer never strips the spoken sentence structure`() {
        val out = TtsNormalizer.normalize("The sun rises in the east!")
        assertTrue(out.contains("sun"))
        assertTrue(out.contains("rises"))
        assertTrue(out.contains("east"))
    }

    @Test
    fun `negative numbers become negative words`() {
        assertEquals("It fell negative five degrees", TtsNormalizer.normalize("It fell -5 degrees"))
    }
}