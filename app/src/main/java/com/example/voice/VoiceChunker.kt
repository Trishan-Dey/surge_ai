package com.example.voice

/**
 * Splits AI responses into speakable chunks for the local TTS engine.
 *
 * Kokoro's notes (VOICES.md) say it "rushes" on utterances over ~400 tokens
 * and weakens on very short ones, so a long reply should be broken into
 * balanced pieces. [chunk] group into sentences/paragraphs and only falls
 * back to hard word-cutting when a single sentence alone exceeds the cap.
 *
 * Pure function \u2014 unit tested, no Android dependencies.
 */
object VoiceChunker {

    /**
     * Target maximum characters per chunk. Tuned to stay comfortably below
     * Kokoro's ~400 token sweet spot for the middle of an utterance.
     */
    const val DEFAULT_MAX_CHARS = 280

    /**
     * Split [text] into chunks of at most [maxChars] characters, trying to
     * break on paragraph (\n\n), then sentence, then clause, then words.
     */
    fun chunk(text: String, maxChars: Int = DEFAULT_MAX_CHARS): List<String> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return emptyList()
        if (cleaned.length <= maxChars) return listOf(cleaned)

        val result = mutableListOf<String>()
        var remaining = cleaned

        while (remaining.length > maxChars) {
            val (piece, rest) = takeLargestPrefix(remaining, maxChars)
            if (piece.isBlank()) break
            result.add(piece.trim())
            remaining = rest.trimStart()
            if (remaining.isEmpty()) break
        }
        if (remaining.isNotBlank()) result.add(remaining.trim())
        return result.filter { it.isNotBlank() }
    }

    private fun takeLargestPrefix(text: String, maxChars: Int): Pair<String, String> {
        val window = text.take(minOf(maxChars, text.length))
        // Try to find a break point within the window, preferring the last
        // paragraph/terminal separator.
        val breaks = BREAKS
        for ((sep, offset) in breaks) {
            val idx = window.lastIndexOf(sep)
            if (idx > 0) {
                val cut = idx + sep.length
                return window.substring(0, cut) to text.substring(cut)
            }
        }
        // Clause-level and word-level fallbacks.
        val clauseIdx = window.lastIndexOf(',')
        if (clauseIdx > 0) {
            return window.substring(0, clauseIdx + 1) to text.substring(clauseIdx + 1)
        }
        val spaceIdx = window.lastIndexOf(' ')
        if (spaceIdx > 0) {
            return window.substring(0, spaceIdx) to text.substring(spaceIdx)
        }
        return window to text.substring(window.length)
    }

    private val BREAKS = arrayOf("\n\n" to 0, "\n" to 0, ". " to 1, "! " to 1, "? " to 1, "; " to 1, ": " to 1)

    // Small words whose trailing period is not a sentence end ("Dr. Smith",
    // "e.g. apples", "U.S. policy").
    private val NON_END_ABBR = setOf(
        "mr", "mrs", "ms", "dr", "prof", "st", "sr", "jr", "vs", "etc", "eg", "ie",
        "approx", "inc", "ltd", "dept", "fig", "eq", "no", "jan", "feb", "mar",
        "apr", "jun", "jul", "aug", "sep", "oct", "nov", "dec", "al", "ul", "us", "uk"
    )

    /**
     * Index (exclusive) of the first natural sentence boundary in [text], or
     * null if the text ends before a complete sentence exists. Understands
     * common abbreviations and initials so "Dr. Smith" is not split at "Dr.".
     */
    internal fun findSentenceCut(text: String): Int? {
        for (i in text.indices) {
            val c = text[i]
            if (c == '\n' && i + 1 < text.length && text[i + 1] == '\n') {
                // Blank-line paragraph break is always a speech boundary.
                return i + 2
            }
            if (c != '.' && c != '!' && c != '?' && c != '…') continue
            if (i < 2) continue
            // The terminator must be followed by whitespace or end of input.
            if (i + 1 < text.length && !text[i + 1].isWhitespace()) continue
            if (c == '.') {
                // Decimal / version / "3."-style sequences are not sentence ends.
                val prev = text[i - 1]
                if (prev.isDigit()) {
                    // A point between digits ("3.14") is not a boundary.
                    if (i + 1 < text.length && text[i + 1].isDigit()) continue
                    // A point followed by a token that resumes an identifier
                    // ("1.2 mission") is not a boundary either.
                    val rest = text.substring(i + 1).trimStart()
                    if (rest.isNotEmpty() && (rest[0].isDigit() || rest[0] == '.' || rest[0] == ',')) continue
                }
                // Abbreviation check, e.g. "Dr." or initials "J. K.".
                val start = text.lastIndexOf(' ', i - 1) + 1
                val word = text.substring(start, i).trimEnd('.').lowercase()
                if (word in NON_END_ABBR) continue
                val dotless = word.replace(".", "")
                if (dotless in NON_END_ABBR) continue
                if (word.length == 1 && word[0].isLetter()) continue
            }
            return i + 1
        }
        return null
    }

    /**
     * The first complete sentence of [text], or null when none has finished.
     * Returns (sentence, remainder) so streaming callers can track consumption
     * by exact character count.
     */
    fun findCompleteSentence(text: String): Pair<String, String>? {
        val cut = findSentenceCut(text) ?: return null
        val prefix = text.substring(0, cut).trim()
        if (prefix.length < 2) return null
        return prefix to text.substring(cut)
    }

    /**
     * Split [text] into natural speech units favoring whole sentences, each
     * at most [maxChars] characters. Short units are merged into the previous
     * chunk unless a single sentence itself exceeds the cap (it is then split
     * on clause/word boundaries, never mid-word).
     */
    fun sentences(text: String, maxChars: Int = DEFAULT_MAX_CHARS, minChars: Int = 60): List<String> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return emptyList()

        val paragraphs = cleaned.split(Regex("\\n\\s*\\n"))
        val units = mutableListOf<String>()
        for (para in paragraphs) {
            var remaining = para.trim()
            while (remaining.isNotEmpty()) {
                val cut = findSentenceCut(remaining)
                if (cut == null) {
                    units.add(remaining.trim())
                    break
                }
                val sentence = remaining.substring(0, cut).trim()
                remaining = remaining.substring(cut)
                if (sentence.isEmpty()) continue
                if (sentence.length <= maxChars) {
                    units.add(sentence)
                } else {
                    // One over-long sentence: split at clause/word level.
                    var overlyLong = sentence
                    while (overlyLong.length > maxChars) {
                        val (piece, rest) = takeLargestPrefix(overlyLong, maxChars)
                        units.add(piece.trim())
                        overlyLong = rest.trimStart()
                    }
                    if (overlyLong.isNotBlank()) units.add(overlyLong.trim())
                }
            }
        }

        val result = mutableListOf<String>()
        var buf = StringBuilder()
        for (u in units) {
            if (buf.isNotEmpty() && buf.length + u.length > maxChars) {
                result.add(buf.toString().trim())
                buf = StringBuilder()
            }
            if (buf.isNotEmpty()) buf.append(' ')
            buf.append(u)
        }
        if (buf.isNotBlank()) result.add(buf.toString().trim())

        // Merge very short leftovers into the previous unit for natural flow.
        if (result.size > 1) {
            val merged = mutableListOf<String>()
            var prev = result.first()
            for (i in 1 until result.size) {
                val cur = result[i]
                if (cur.length < minChars && prev.length + cur.length <= maxChars) {
                    prev = "$prev $cur"
                } else {
                    merged.add(prev)
                    prev = cur
                }
            }
            merged.add(prev)
            return merged
        }
        return result
    }
}
