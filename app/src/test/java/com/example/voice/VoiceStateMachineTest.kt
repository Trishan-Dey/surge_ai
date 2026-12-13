package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceStateMachineTest {

    @Test
    fun `happy path traverses to speaking then idle`() {
        val m = VoiceStateMachine()
        val e = m.beginTurn()
        assertEquals(VoiceStateMachine.State.LISTENING, m.state.value)
        assertTrue(m.advanceTo(VoiceStateMachine.State.TRANSCRIBING, e))
        assertTrue(m.advanceTo(VoiceStateMachine.State.THINKING, e))
        assertTrue(m.advanceTo(VoiceStateMachine.State.GENERATING, e))
        assertTrue(m.advanceTo(VoiceStateMachine.State.SPEAKING, e))
        assertTrue(m.advanceTo(VoiceStateMachine.State.IDLE, e))
    }

    @Test
    fun `stale epoch cannot advance or speak`() {
        val m = VoiceStateMachine()
        val e = m.beginTurn()
        m.cancel(e)
        assertFalse(m.advanceTo(VoiceStateMachine.State.SPEAKING, e - 1))
        assertFalse(m.isActive(e - 1))
    }

    @Test
    fun `interruption only from speaking`() {
        val m = VoiceStateMachine()
        val e = m.beginTurn()
        assertFalse(m.interrupt(e))
        m.advanceTo(VoiceStateMachine.State.TRANSCRIBING, e)
        m.advanceTo(VoiceStateMachine.State.THINKING, e)
        m.advanceTo(VoiceStateMachine.State.GENERATING, e)
        m.advanceTo(VoiceStateMachine.State.SPEAKING, e)
        assertTrue(m.interrupt(e))
        assertEquals(VoiceStateMachine.State.INTERRUPTED, m.state.value)
    }

    @Test
    fun `illegal jumps rejected`() {
        val m = VoiceStateMachine()
        val e = m.beginTurn()
        assertFalse(m.advanceTo(VoiceStateMachine.State.SPEAKING, e))
    }
}
