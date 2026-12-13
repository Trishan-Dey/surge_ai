package com.example.voice.neural

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Pure protocol helpers for the Edge neural speech service (WebSocket
 * transport). Everything here is side-effect free and unit-tested, so the
 * network layer ([EdgeTtsClient]) only has to move bytes.
 *
 * ## Why this is isolated
 *
 * The service this speaks to is the same one Microsoft Edge's read-aloud uses.
 * It is not a contracted, versioned public API: Microsoft can change the
 * endpoint, the client token or the authentication token at any time. It is
 * therefore kept behind [NeuralSynthesisClient] so Surge can swap in another
 * neural provider (or drop to the on-device engine) without touching the
 * playback pipeline, the settings, or the UI.
 */
object EdgeProtocol {

    /** Public client token sent by Edge's own read-aloud feature. */
    const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"

    /**
     * Current synthesis host (Microsoft Edge 155+). Since October 2026 the
     * legacy read-aloud host answers the WebSocket handshake with HTTP 403 in
     * most regions, so this is tried first.
     */
    private const val WSS_ENDPOINT = "wss://api.msedgeservices.com/tts/cognitiveservices/websocket/v1"

    /** Legacy host, kept as a fallback for regions still served by it. */
    private const val WSS_LEGACY_ENDPOINT =
        "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"

    /** Chromium build the service expects the token version to describe. */
    const val SEC_MS_GEC_VERSION = "1-143.0.3650.75"

    /** 24 kHz mono MP3 at 48 kbps — the format the reference project used. */
    const val OUTPUT_FORMAT = "audio-24khz-48kbitrate-mono-mp3"

    /** Seconds between 1601-01-01 (Windows epoch) and 1970-01-01. */
    private const val WINDOWS_EPOCH_OFFSET_SECONDS = 11_644_473_600L

    /** The authentication token is valid in 5-minute windows. */
    private const val GEC_WINDOW_SECONDS = 300L

    /**
     * Builds the WebSocket URL, including the time-based auth token.
     *
     * [legacyHost] selects the pre-migration read-aloud host, which takes the
     * same client token under its old `TrustedClientToken` parameter name.
     */
    fun connectUrl(connectionId: String, secMsGec: String, legacyHost: Boolean = false): String =
        buildString {
            if (legacyHost) {
                append(WSS_LEGACY_ENDPOINT)
                append("?TrustedClientToken=").append(TRUSTED_CLIENT_TOKEN)
            } else {
                append(WSS_ENDPOINT)
                append("?Ocp-Apim-Subscription-Key=").append(TRUSTED_CLIENT_TOKEN)
            }
            append("&ConnectionId=").append(connectionId)
            append("&Sec-MS-GEC=").append(secMsGec)
            append("&Sec-MS-GEC-Version=").append(SEC_MS_GEC_VERSION)
        }

    /** Random 32-character hex connection id, the shape the service expects. */
    fun connectionId(random: java.util.Random): String = buildString(32) {
        repeat(32) { append("0123456789abcdef"[random.nextInt(16)]) }
    }

    /**
     * Time-window authenticated token: SHA-256 of the Windows-epoch tick count
     * (rounded down to a 5-minute boundary) followed by the client token,
     * hex-encoded uppercase.
     */
    fun secMsGec(nowEpochSeconds: Long): String {
        val windowsSeconds = nowEpochSeconds + WINDOWS_EPOCH_OFFSET_SECONDS
        val rounded = windowsSeconds - (windowsSeconds % GEC_WINDOW_SECONDS)
        val ticks = rounded * 10_000_000L
        return sha256Hex("$ticks$TRUSTED_CLIENT_TOKEN").uppercase(Locale.ROOT)
    }

    /** Request timestamp header format used by the service. */
    fun timestamp(date: Date = Date()): String {
        val format = SimpleDateFormat(
            "EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'",
            Locale.US
        )
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(date)
    }

    /** `Path:speech.config` payload (audio format + boundary options). */
    val SPEECH_CONFIG_JSON: String =
        """{"context":{"synthesis":{"audio":{"metadataoptions":""" +
            """{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},""" +
            """"outputFormat":"$OUTPUT_FORMAT"}}}}"""

    fun speechConfigFrame(timestamp: String): String = buildString {
        append("X-Timestamp:").append(timestamp).append("\r\n")
        append("Content-Type:application/json; charset=utf-8\r\n")
        append("Path:speech.config\r\n\r\n")
        append(SPEECH_CONFIG_JSON)
    }

    fun ssmlFrame(requestId: String, timestamp: String, ssml: String): String = buildString {
        append("X-RequestId:").append(requestId).append("\r\n")
        append("Content-Type:application/ssml+xml\r\n")
        append("X-Timestamp:").append(timestamp).append("\r\n")
        append("Path:ssml\r\n\r\n")
        append(ssml)
    }

    /** Speaking rate as SSML percentage: 1.0 -> +0%, 1.25 -> +25%. */
    fun ratePercent(speed: Float): Int =
        ((speed.coerceIn(0.5f, 2.0f) - 1.0f) * 100f).roundToInt()

    /** Pitch as an SSML Hz offset: 1.0 -> +0Hz, 1.2 -> +10Hz. */
    fun pitchHz(pitch: Float): Int =
        ((pitch.coerceIn(0.5f, 1.5f) - 1.0f) * 50f).roundToInt()

    /**
     * One SSML document for a single speech segment. Long replies are already
     * split into sentences by the caller, so each request stays short enough
     * for low first-audio latency.
     */
    fun ssml(
        text: String,
        voiceId: String,
        languageTag: String,
        ratePercent: Int = 0,
        pitchHz: Int = 0
    ): String = buildString {
        append("""<speak version="1.0" xmlns="http://www.w3.org/2001/10/synthesis" """)
        append("""xmlns:mstts="https://www.w3.org/2001/mstts" xml:lang="$languageTag">""")
        append("""<voice name="$voiceId">""")
        append("""<prosody rate="${signed(ratePercent)}%" pitch="${signed(pitchHz)}Hz">""")
        append(escape(text))
        append("</prosody></voice></speak>")
    }

    fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun signed(value: Int): String = if (value >= 0) "+$value" else "$value"

    /** A text (control) frame received from the service. */
    data class ServerFrame(val headers: Map<String, String>, val body: String) {
        val path: String get() = headers["path"].orEmpty()
    }

    fun parseTextFrame(raw: String): ServerFrame {
        val separator = raw.indexOf("\r\n\r\n")
        val headerBlock = if (separator >= 0) raw.substring(0, separator) else raw
        val body = if (separator >= 0) raw.substring(separator + 4) else ""
        val headers = LinkedHashMap<String, String>()
        headerBlock.split("\r\n").forEach { line ->
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase(Locale.ROOT)] =
                    line.substring(colon + 1).trim()
            }
        }
        return ServerFrame(headers, body)
    }

    /**
     * Binary frames are: 2-byte big-endian header length, header, audio bytes.
     * Returns the audio payload, or null when the frame carries no audio.
     */
    fun audioPayload(frame: ByteArray): ByteArray? {
        if (frame.size < 2) return null
        val headerLength = ((frame[0].toInt() and 0xFF) shl 8) or (frame[1].toInt() and 0xFF)
        val start = 2 + headerLength
        if (start >= frame.size) return null
        return frame.copyOfRange(start, frame.size)
    }

    /** Stable cache key for one synthesized segment. */
    fun cacheKey(voiceId: String, text: String, ratePercent: Int, pitchHz: Int): String =
        sha256Hex("$voiceId|$ratePercent|$pitchHz|$text")

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
