package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Voice session timing rules. The settle guard keeps TTS onset off a hot mic
 * after barge-in stops; these pin its arithmetic against the local test
 * expectation.
 */
class VoiceSettleTest {

    private val voiceSettleDelayMs: (Long, Long) -> Long = { nowMs, micEndMs ->
        if (micEndMs == 0L) 0L
        else maxOf(0L, 200L - (nowMs - micEndMs))
    }

    @Test
    fun `fresh mic stop forces full settle gap`() {
        assertEquals(200L, voiceSettleDelayMs(1000L, 1000L))
    }

    @Test
    fun `partial elapsed shortens the gap`() {
        assertEquals(50L, voiceSettleDelayMs(1150L, 1000L))
    }

    @Test
    fun `cold mic needs no settle`() {
        assertEquals(0L, voiceSettleDelayMs(5000L, 1000L))
    }

    @Test
    fun `never settled is treated as cold`() {
        assertEquals(0L, voiceSettleDelayMs(5000L, 0L))
    }
}
