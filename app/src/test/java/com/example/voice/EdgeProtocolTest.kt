package com.example.voice

import com.example.voice.neural.EdgeProtocol
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeProtocolTest {

    // --- Voice catalogue ----------------------------------------------------

    @Test
    fun `five neural voices keep their exact service ids`() {
        val ids = SurgeVoices.NEURAL.map { it.neuralVoiceId }
        assertEquals(
            listOf(
                "en-GB-RyanNeural",
                "en-GB-ThomasNeural",
                "en-US-GuyNeural",
                "en-US-ChristopherNeural",
                "en-IE-EmilyNeural"
            ),
            ids
        )
        assertEquals(
            listOf("Ryan", "Thomas", "Guy", "Christopher", "Emily"),
            SurgeVoices.NEURAL.map { it.displayName }
        )
    }

    @Test
    fun `ryan is the default voice and emily is the feminine alternative`() {
        assertEquals("RYAN", SurgeVoices.DEFAULT.id)
        assertEquals("RYAN", SurgeVoices.byId(null).id)
        assertEquals("RYAN", SurgeVoices.byId("Default").id)
        val emily = SurgeVoices.byId("EMILY")
        assertTrue(emily.feminine)
        assertEquals("en-IE-EmilyNeural", emily.neuralVoiceId)
    }

    @Test
    fun `local voices stay selectable and are not neural`() {
        // Nova/Atlas/Luna/Pulse were retired in 2.00; "Surge" is the only
        // on-device catalogue voice that remains selectable.
        assertEquals(listOf("SURGE"), SurgeVoices.LOCAL.map { it.id })
        assertTrue(SurgeVoices.LOCAL.all { it.engine == VoiceEngine.LOCAL && it.neuralVoiceId == null })
    }

    // --- SSML ---------------------------------------------------------------

    @Test
    fun `ssml carries the voice id and escaped text`() {
        val ssml = EdgeProtocol.ssml(
            text = "Tom & Jerry <2> \"quoted\"",
            voiceId = "en-GB-RyanNeural",
            languageTag = "en-GB",
            ratePercent = 10,
            pitchHz = 0
        )
        assertTrue(ssml.contains("""xml:lang="en-GB""""))
        assertTrue(ssml.contains("""<voice name="en-GB-RyanNeural">"""))
        assertTrue(ssml.contains("""rate="+10%""""))
        assertTrue(ssml.contains("""pitch="+0Hz""""))
        assertTrue(ssml.contains("Tom &amp; Jerry &lt;2&gt; &quot;quoted&quot;"))
    }

    @Test
    fun `negative delivery offsets stay signed`() {
        val ssml = EdgeProtocol.ssml("Slower", "en-US-GuyNeural", "en-US", -20, -5)
        assertTrue(ssml.contains("""rate="-20%""""))
        assertTrue(ssml.contains("""pitch="-5Hz""""))
    }

    @Test
    fun `speed converts to an ssml percentage and clamps`() {
        assertEquals(0, EdgeProtocol.ratePercent(1.0f))
        assertEquals(25, EdgeProtocol.ratePercent(1.25f))
        assertEquals(-25, EdgeProtocol.ratePercent(0.75f))
        assertEquals(-50, EdgeProtocol.ratePercent(0.1f))
        assertEquals(100, EdgeProtocol.ratePercent(3.0f))
    }

    // --- Transport ----------------------------------------------------------

    @Test
    fun `connect url targets the current host with the subscription key param`() {
        val url = EdgeProtocol.connectUrl("abc123", "TOKEN")
        assertTrue(url.startsWith("wss://api.msedgeservices.com/tts/cognitiveservices/websocket/v1"))
        assertTrue(url.contains("Ocp-Apim-Subscription-Key=${EdgeProtocol.TRUSTED_CLIENT_TOKEN}"))
        assertTrue(url.contains("ConnectionId=abc123"))
        assertTrue(url.contains("Sec-MS-GEC=TOKEN"))
        assertTrue(url.contains("Sec-MS-GEC-Version=${EdgeProtocol.SEC_MS_GEC_VERSION}"))
    }

    @Test
    fun `legacy host keeps its own key parameter`() {
        val url = EdgeProtocol.connectUrl("abc123", "TOKEN", legacyHost = true)
        assertTrue(url.startsWith("wss://speech.platform.bing.com/"))
        assertTrue(url.contains("TrustedClientToken=${EdgeProtocol.TRUSTED_CLIENT_TOKEN}"))
        assertTrue(url.contains("ConnectionId=abc123"))
    }

    @Test
    fun `sec ms gec is stable inside a five minute window and changes across it`() {
        val token = EdgeProtocol.secMsGec(1_700_000_000L)
        assertEquals(64, token.length)
        assertEquals(token.uppercase(), token)
        assertTrue(token.all { it in "0123456789ABCDEF" })
        assertEquals(token, EdgeProtocol.secMsGec(1_700_000_000L + 10))
        assertNotEquals(token, EdgeProtocol.secMsGec(1_700_000_000L + 301))
    }

    @Test
    fun `speech config frame announces the audio format`() {
        val frame = EdgeProtocol.speechConfigFrame("STAMP")
        assertTrue(frame.contains("Path:speech.config"))
        assertTrue(frame.contains(EdgeProtocol.OUTPUT_FORMAT))
        assertTrue(frame.endsWith(EdgeProtocol.SPEECH_CONFIG_JSON))
    }

    @Test
    fun `ssml frame sets request id and path`() {
        val frame = EdgeProtocol.ssmlFrame("req-1", "STAMP", "<speak/>")
        assertTrue(frame.startsWith("X-RequestId:req-1\r\n"))
        assertTrue(frame.contains("Path:ssml\r\n\r\n<speak/>"))
    }

    @Test
    fun `connection ids are 32 hex characters`() {
        val id = EdgeProtocol.connectionId(Random(42))
        assertEquals(32, id.length)
        assertTrue(id.all { it in "0123456789abcdef" })
    }

    @Test
    fun `text frames expose their path`() {
        val frame = EdgeProtocol.parseTextFrame(
            "X-RequestId:abc\r\nPath:turn.end\r\n\r\n{}"
        )
        assertEquals("turn.end", frame.path)
        assertEquals("{}", frame.body)
    }

    @Test
    fun `binary audio frames drop the length prefixed header`() {
        val header = "Path:audio".toByteArray()
        val audio = byteArrayOf(1, 2, 3, 4)
        val frame = byteArrayOf(
            (header.size shr 8).toByte(),
            (header.size and 0xFF).toByte()
        ) + header + audio
        assertEquals(audio.toList(), EdgeProtocol.audioPayload(frame)?.toList())

        val headerOnly = byteArrayOf(0, 2, 65, 66)
        assertNull(EdgeProtocol.audioPayload(headerOnly))
    }

    @Test
    fun `cache keys are stable per voice and text`() {
        val first = EdgeProtocol.cacheKey("en-GB-RyanNeural", "Hello.", 0, 0)
        assertEquals(first, EdgeProtocol.cacheKey("en-GB-RyanNeural", "Hello.", 0, 0))
        assertNotEquals(first, EdgeProtocol.cacheKey("en-US-GuyNeural", "Hello.", 0, 0))
        assertNotEquals(first, EdgeProtocol.cacheKey("en-GB-RyanNeural", "Hello.", 20, 0))
        assertEquals(64, first.length)
    }
}
