package com.example.voice.edge

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Wire protocol for Microsoft Edge's neural read-aloud WebSocket.
 *
 * Values are the current Chromium build advertised by `edge-tts` 7.4.x. They
 * are constants, not user input, and are never generated from model output.
 */
object EdgeTtsProtocol {

    const val TRUSTED_CLIENT_TOKEN = EdgeTtsToken.TRUSTED_CLIENT_TOKEN
    const val CHROMIUM_FULL_VERSION = "143.0.3650.75"
    const val SEC_MS_GEC_VERSION = "2-$CHROMIUM_FULL_VERSION"
    const val AUDIO_FORMAT = "audio-24khz-48kbitrate-mono-mp3"

    private const val BASE =
        "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"

    /** Full WSS URL including the rotating token and a fresh connection id. */
    fun url(connectionId: String, token: String): String =
        "$BASE?TrustedClientToken=$TRUSTED_CLIENT_TOKEN" +
            "&ConnectionId=$connectionId" +
            "&Sec-MS-GEC=$token" +
            "&Sec-MS-GEC-Version=$SEC_MS_GEC_VERSION"

    fun newConnectionId(): String =
        UUID.randomUUID().toString().replace("-", "")

    fun dateToProtocolString(nowMs: Long = System.currentTimeMillis()): String {
        val format = SimpleDateFormat(
            "EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'",
            Locale.US
        )
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date(nowMs))
    }

    /** Browser-like headers; the Origin is the Edge read-aloud extension. */
    fun webSocketHeaders(): Map<String, String> = linkedMapOf(
        "Pragma" to "no-cache",
        "Cache-Control" to "no-cache",
        "Origin" to "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold",
        "User-Agent" to
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 " +
            "Edg/143.0.0.0",
        "Accept-Encoding" to "gzip, deflate, br, zstd",
        "Accept-Language" to "en-US,en;q=0.9"
    )

    /** First message: requests MP3 output and enables word boundaries. */
    fun speechConfigMessage(
        timestamp: String = dateToProtocolString(),
        wordBoundary: Boolean = true
    ): String {
        val wd = if (wordBoundary) "true" else "false"
        val sq = if (wordBoundary) "false" else "true"
        return "X-Timestamp:$timestamp\r\n" +
            "Content-Type:application/json; charset=utf-8\r\n" +
            "Path:speech.config\r\n\r\n" +
            "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{" +
            "\"sentenceBoundaryEnabled\":\"$sq\",\"wordBoundaryEnabled\":\"$wd\"" +
            "},\"outputFormat\":\"$AUDIO_FORMAT\"}}}}"
    }

    /** Second message: the SSML request, addressed to one voice. */
    fun ssmlMessage(
        requestId: String,
        timestamp: String,
        ssml: String
    ): String = "X-RequestId:$requestId\r\n" +
        "Content-Type:application/ssml+xml\r\n" +
        "X-Timestamp:$timestamp\r\n" +
        "Path:ssml\r\n\r\n" +
        ssml

    /** Cumulative audio bytes and the wire packet id, if present. */
    data class AudioPacket(val audio: ByteArray, val contentId: String?)

    /**
     * Parse a binary frame: 2-byte big-endian header length, header text, then
     * the MP3 payload. Returns null for frames without an audio payload.
     */
    fun parseBinaryFrame(frame: ByteArray): AudioPacket? {
        if (frame.size < 2) return null
        val headerLength =
            ((frame[0].toInt() and 0xFF) shl 8) or (frame[1].toInt() and 0xFF)
        if (headerLength + 2 > frame.size) return null
        val header = String(frame, 2, headerLength, Charsets.UTF_8)
        var path = ""
        var contentId: String? = null
        for (line in header.split("\r\n")) {
            val separator = line.indexOf(':')
            if (separator <= 0) continue
            val key = line.substring(0, separator).trim()
            val value = line.substring(separator + 1).trim()
            when {
                key.equals("Path", ignoreCase = true) -> path = value
                key.equals("X-RequestId", ignoreCase = true) -> contentId = value
            }
        }
        if (!path.equals("audio", ignoreCase = true)) return null
        val start = 2 + headerLength
        if (start >= frame.size) return null
        return AudioPacket(frame.copyOfRange(start, frame.size), contentId)
    }

    /** Parse a text frame into its `Path:` header and JSON/plain payload. */
    fun parseTextFrame(text: String): TextFrame? {
        val separator = text.indexOf("\r\n\r\n")
        if (separator < 0) return null
        val header = text.substring(0, separator)
        val body = text.substring(separator + 4)
        var path = ""
        for (line in header.split("\r\n")) {
            val idx = line.indexOf(':')
            if (idx > 0 && line.substring(0, idx).trim().equals("Path", true)) {
                path = line.substring(idx + 1).trim()
            }
        }
        return TextFrame(path, body)
    }

    data class TextFrame(val path: String, val body: String)

    /** Convert `en-GB-RyanNeural` to the SSML `(en-GB, RyanNeural)` form. */
    fun ssmlVoiceName(shortName: String): String {
        val trimmed = shortName.trim()
        val split = trimmed.lastIndexOf('-')
        if (split <= 0 || split == trimmed.length - 1) return trimmed
        val language = trimmed.substring(0, split)
        val name = trimmed.substring(split + 1)
        return "Microsoft Server Speech Text to Speech Voice ($language, $name)"
    }

    fun ratePercent(speed: Float): String {
        val percent = ((speed.coerceIn(0.5f, 2.0f) - 1f) * 100f).roundToInt()
        return if (percent >= 0) "+$percent%" else "$percent%"
    }

    fun volumePercent(volume: Float): String {
        val percent = ((volume.coerceIn(0f, 2f) - 1f) * 100f).roundToInt()
        return if (percent >= 0) "+$percent%" else "$percent%"
    }

    fun pitchHz(pitch: Float): String {
        // 1.0 = neutral; map to a small, natural ±Hz range.
        val hz = ((pitch.coerceIn(0.5f, 2f) - 1f) * 50f).roundToInt()
        return if (hz >= 0) "+${hz}Hz" else "${hz}Hz"
    }

    /**
     * Build SSML. [text] is escaped so it can never inject markup or a
     * different voice; only the registered voice id is interpolated.
     */
    fun buildSsml(
        voiceShortName: String,
        text: String,
        speed: Float = 1.0f,
        pitch: Float = 1.0f,
        volume: Float = 1.0f
    ): String =
        "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
            "<voice name='${escapeSsml(ssmlVoiceName(voiceShortName))}'>" +
            "<prosody pitch='${pitchHz(pitch)}' rate='${ratePercent(speed)}' " +
            "volume='${volumePercent(volume)}'>" +
            escapeSsml(text) +
            "</prosody></voice></speak>"

    fun escapeSsml(text: String): String {
        val out = StringBuilder(text.length + 16)
        for (ch in text) {
            when (ch) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '\'' -> out.append("&apos;")
                '"' -> out.append("&quot;")
                else -> out.append(ch)
            }
        }
        return out.toString()
    }
}
