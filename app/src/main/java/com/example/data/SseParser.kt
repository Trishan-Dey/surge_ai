package com.example.data

/**
 * Minimal Server-Sent Events (SSE) parser.
 *
 * The cloud AI providers (Gemini `?alt=sse`, OpenAI-compatible
 * `"stream": true`, Anthropic `"stream": true`) all stream replies as SSE:
 * lines of `event:` / `data:` pairs terminated by a blank line. This extracts
 * the `data:` payloads so each streamed event can be parsed as JSON.
 *
 * Pure Kotlin (no Android / OkHttp dependency) so the streaming protocol can
 * be unit-tested directly.
 */
object SseParser {

    /**
     * Extract every `data:` payload from one raw SSE event block. Non-data
     * lines (`event:`, `id:`, `retry:`, comments) are ignored. Multi-line
     * data payloads are re-joined with '\n', matching the SSE spec.
     *
     * @param raw the raw text between two blank lines (may contain newlines)
     * @return the decoded data payloads that had a non-blank `data:` prefix
     */
    fun dataPayloads(raw: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        for (line in raw.lineSequence()) {
            if (line.isEmpty()) {
                flush(current, out)
            } else if (line.startsWith("data:")) {
                if (current.isNotEmpty()) current.append('\n')
                current.append(line.substring(5).trimStart(' '))
            }
            // other SSE field types (event:, id:, retry:, comments) are ignored
        }
        flush(current, out)
        return out
    }

    private fun flush(buffer: StringBuilder, out: MutableList<String>) {
        if (buffer.isEmpty()) return
        val payload = buffer.toString()
        if (payload.isNotBlank()) out.add(payload)
        buffer.clear()
    }
}