package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SseParserTest {

    @Test
    fun singleDataLine() {
        val raw = "data: {\"text\":\"hi\"}"
        assertEquals(listOf("{\"text\":\"hi\"}"), SseParser.dataPayloads(raw))
    }

    @Test
    fun multilineDataIsRejoined() {
        val raw = "event: message\ndata: {\"part\":1}\ndata: {\"part\":2}\nid: 42"
        assertEquals(listOf("{\"part\":1}\n{\"part\":2}"), SseParser.dataPayloads(raw))
    }

    @Test
    fun twoEventsInOneBlock() {
        val raw = "data: {\"a\":1}\n\ndata: {\"b\":2}\n"
        assertEquals(listOf("{\"a\":1}", "{\"b\":2}"), SseParser.dataPayloads(raw))
    }

    @Test
    fun nonDataLinesIgnored() {
        val raw = "data: {\"ok\":true}\n: a comment\nretry: 3000\n\n"
        assertEquals(listOf("{\"ok\":true}"), SseParser.dataPayloads(raw))
    }

    @Test
    fun blankPayloadSkipped() {
        assertEquals(emptyList<String>(), SseParser.dataPayloads("data:\n"))
    }

    @Test
    fun openAiDoneSentinelSurvives() {
        assertEquals(listOf("[DONE]"), SseParser.dataPayloads("data: [DONE]\n"))
    }

    @Test
    fun leadingSpaceAfterColonTrimmed() {
        assertEquals(listOf("{\"x\":1}"), SseParser.dataPayloads("data:  {\"x\":1}"))
    }
}