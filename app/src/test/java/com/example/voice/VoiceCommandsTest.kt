package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for natural Surge voice command recognition. Every phrasing should
 * map to the right command regardless of capitalization or terminal punctuation.
 */
class VoiceCommandsTest {

    @Test
    fun `plain dictation is not a command`() {
        assertTrue(VoiceCommands.recognize("what is kotlin") is VoiceCommand.None)
        assertTrue(VoiceCommands.recognize("can you write a function") is VoiceCommand.None)
    }

    @Test
    fun `web search with query`() {
        assertEquals(
            VoiceCommand.WebSearch("best practices"),
            VoiceCommands.recognize("search the web for best practices")
        )
        assertEquals(
            VoiceCommand.WebSearch("kotlin coroutines"),
            VoiceCommands.recognize("search web for kotlin coroutines.")
        )
        assertEquals(
            VoiceCommand.WebSearch("kotlin"),
            VoiceCommands.recognize("web search kotlin")
        )
    }

    @Test
    fun `web search without query`() {
        assertEquals(VoiceCommand.WebSearch(""), VoiceCommands.recognize("search the web"))
        assertEquals(VoiceCommand.WebSearch(""), VoiceCommands.recognize("search the web."))
    }

    @Test
    fun `clear chat variants`() {
        assertTrue(VoiceCommands.recognize("clear this chat") is VoiceCommand.ClearChat)
        assertTrue(VoiceCommands.recognize("clear chat history") is VoiceCommand.ClearChat)
        assertTrue(VoiceCommands.recognize("wipe the conversation") is VoiceCommand.ClearChat)
        assertTrue(VoiceCommands.recognize("delete all messages") is VoiceCommand.ClearChat)
    }

    @Test
    fun `stop speaking variants`() {
        assertTrue(VoiceCommands.recognize("stop speaking") is VoiceCommand.StopSpeaking)
        assertTrue(VoiceCommands.recognize("stop talking") is VoiceCommand.StopSpeaking)
        assertTrue(VoiceCommands.recognize("stop") is VoiceCommand.StopSpeaking)
        assertTrue(VoiceCommands.recognize("shut up") is VoiceCommand.StopSpeaking)
    }

    @Test
    fun `read aloud variants`() {
        assertTrue(VoiceCommands.recognize("read that aloud") is VoiceCommand.ReadAloud)
        assertTrue(VoiceCommands.recognize("read it out loud") is VoiceCommand.ReadAloud)
        assertTrue(VoiceCommands.recognize("read aloud") is VoiceCommand.ReadAloud)
        assertTrue(VoiceCommands.recognize("read the last reply") is VoiceCommand.ReadAloud)
    }

    @Test
    fun `create image with prompt`() {
        assertEquals(
            VoiceCommand.CreateImage("a cat on a bike"),
            VoiceCommands.recognize("create an image of a cat on a bike")
        )
        assertEquals(
            VoiceCommand.CreateImage("mountains"),
            VoiceCommands.recognize("make a picture of mountains")
        )
    }

    @Test
    fun `open settings variants`() {
        assertTrue(VoiceCommands.recognize("open settings") is VoiceCommand.OpenSettings)
        assertTrue(VoiceCommands.recognize("go to my settings.") is VoiceCommand.OpenSettings)
    }

    @Test
    fun `cancel variants`() {
        assertTrue(VoiceCommands.recognize("never mind") is VoiceCommand.Cancel)
        assertTrue(VoiceCommands.recognize("forget it") is VoiceCommand.Cancel)
        assertTrue(VoiceCommands.recognize("cancel that") is VoiceCommand.Cancel)
    }

    @Test
    fun `explain and summarize auto send`() {
        assertEquals(VoiceCommand.AutoSend("Explain this."), VoiceCommands.recognize("Explain this."))
        assertEquals(VoiceCommand.AutoSend("Summarize that."), VoiceCommands.recognize("Summarize that."))
        assertEquals(VoiceCommand.AutoSend("Explain how coroutines work."), VoiceCommands.recognize("Explain how coroutines work."))
    }

    @Test
    fun `commands win over dictation routing`() {
        assertTrue(VoiceCommands.recognize("read that") is VoiceCommand.ReadAloud)
        assertTrue(VoiceCommands.recognize("stop speaking now") is VoiceCommand.StopSpeaking)
        assertTrue(VoiceCommands.recognize("open settings please") is VoiceCommand.None)
    }
}