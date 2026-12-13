package com.example.voice.edge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeTtsProtocolTest {

    @Test
    fun ssmlVoiceNameMatchesMicrosoftFormat() {
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (en-GB, RyanNeural)",
            EdgeTtsProtocol.ssmlVoiceName("en-GB-RyanNeural")
        )
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (en-IE, EmilyNeural)",
            EdgeTtsProtocol.ssmlVoiceName("en-IE-EmilyNeural")
        )
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (en-US, ChristopherNeural)",
            EdgeTtsProtocol.ssmlVoiceName("en-US-ChristopherNeural")
        )
    }

    @Test
    fun ssmlEscapesUserText() {
        val ssml = EdgeTtsProtocol.buildSsml(
            "en-GB-RyanNeural",
            "Tom & Jerry <script>alert('x')</script>"
        )
        assertTrue(ssml.contains("Tom &amp; Jerry"))
        assertTrue(ssml.contains("&lt;script&gt;"))
        assertTrue(ssml.contains("&apos;x&apos;"))
        assertTrue(!ssml.contains("<script>"))
    }

    @Test
    fun rateAndVolumeFormatting() {
        assertEquals("+0%", EdgeTtsProtocol.ratePercent(1.0f))
        assertEquals("+25%", EdgeTtsProtocol.ratePercent(1.25f))
        assertEquals("-20%", EdgeTtsProtocol.ratePercent(0.8f))
        assertEquals("+0Hz", EdgeTtsProtocol.pitchHz(1.0f))
        assertEquals("-25Hz", EdgeTtsProtocol.pitchHz(0.5f))
    }

    @Test
    fun urlContainsRequiredQueryParameters() {
        val url = EdgeTtsProtocol.url("abc123", "TOKEN")
        assertTrue(url.startsWith("wss://"))
        assertTrue(url.contains("TrustedClientToken="))
        assertTrue(url.contains("ConnectionId=abc123"))
        assertTrue(url.contains("Sec-MS-GEC=TOKEN"))
        assertTrue(url.contains("Sec-MS-GEC-Version=2-143.0.3650.75"))
    }

    @Test
    fun speechConfigRequestsMp3AndWordBoundaries() {
        val message = EdgeTtsProtocol.speechConfigMessage(timestamp = "STAMP")
        assertTrue(message.contains("Path:speech.config"))
        assertTrue(message.contains("\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\""))
        assertTrue(message.contains("\"wordBoundaryEnabled\":\"true\""))
    }

    @Test
    fun binaryFrameParsingStripsHeader() {
        val header = "Path:audio\r\nX-RequestId:r1"
        val payload = byteArrayOf(1, 2, 3, 4)
        val frame = ByteArray(2 + header.toByteArray().size + payload.size)
        val headerBytes = header.toByteArray(Charsets.UTF_8)
        frame[0] = ((headerBytes.size ushr 8) and 0xFF).toByte()
        frame[1] = (headerBytes.size and 0xFF).toByte()
        headerBytes.copyInto(frame, 2)
        payload.copyInto(frame, 2 + headerBytes.size)

        val packet = EdgeTtsProtocol.parseBinaryFrame(frame)
        assertTrue(packet != null)
        assertEquals("r1", packet!!.contentId)
        assertTrue(packet.audio.contentEquals(payload))
    }

    @Test
    fun nonAudioFrameIsIgnored() {
        val header = "Path:turn.start"
        val frame = ByteArray(2 + header.toByteArray().size)
        val headerBytes = header.toByteArray(Charsets.UTF_8)
        frame[0] = ((headerBytes.size ushr 8) and 0xFF).toByte()
        frame[1] = (headerBytes.size and 0xFF).toByte()
        headerBytes.copyInto(frame, 2)
        assertNull(EdgeTtsProtocol.parseBinaryFrame(frame))
    }

    @Test
    fun textFrameSplitsHeadersAndBody() {
        val frame = EdgeTtsProtocol.parseTextFrame(
            "Path:turn.end\r\nContent-Type:application/json\r\n\r\n{}"
        )
        assertEquals("turn.end", frame!!.path)
        assertEquals("{}", frame.body)
    }
}
