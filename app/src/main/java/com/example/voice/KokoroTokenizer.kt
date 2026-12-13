package com.example.voice

/**
 * Converts the phoneme stream (from [KokoroPhonemizer]) into the integer token
 * ids the Kokoro v1.0 ONNX export expects.
 *
 * Kokoro v1.0 (onnx-community/Kokoro-82M-v1.0-ONNX) uses a character-level
 * vocabulary (see its tokenizer.json). Each UTF-8 grapheme / IPA symbol maps to
 * one id, a U+0020 space inside the phone stream maps to the space token (id
 * 16) that separates words, and the whole sequence is framed with the pad
 * token `$` (id 0) on BOTH ends:
 *
 *     [0, token, token, ..., 0]      (max length 512; <= 510 real tokens)
 *
 * There is NO end-of-sequence token. `style` / voice is selected by the caller
 * using the real token count (number of ids before the two padding frames).
 *
 * [symbolToId] mirrors the official vocab (a stable, hand-transcribed copy of
 * tokenizer.json) plus a few ASCII fallbacks so a plain letter never drops a
 * phoneme silently. Encoding is codepoint-level: a word run like `həlˈoʊ`
 * becomes the ids for `h` `ə` `l` `ˈ` `o` `ʊ`, matching the reference token
 * stream the model was trained with (stress marks precede the stressed vowel,
 * diphthongs are two separate phones, `ː` is its own lengthening phone).
 *
 * Pure, unit-testable; no Android dependencies.
 */
object KokoroTokenizer {

    const val PAD_ID = 0
    const val MAX_SEQ = 512
    const val MAX_TOKENS = 510

    /** Official Kokoro v1.0 vocabulary (id 0 = `$` pad). */
    private val idToSymbol: Map<Int, String> = mapOf(
        0 to "$", 1 to ";", 2 to ":", 3 to ",", 4 to ".", 5 to "!", 6 to "?",
        9 to "\u2014", 10 to "\u2026", 11 to "\"", 12 to "(", 13 to ")", 14 to "\u201c", 15 to "\u201d", 16 to " ",
        17 to "\u0303", 18 to "\u02a3", 19 to "\u02a5", 20 to "\u02a6", 21 to "\u02a8", 22 to "\u1d5d", 23 to "\uab67",
        24 to "A", 25 to "I", 31 to "O", 33 to "Q", 35 to "S", 36 to "T", 39 to "W", 41 to "Y", 42 to "\u1d4a",
        43 to "a", 44 to "b", 45 to "c", 46 to "d", 47 to "e", 48 to "f", 50 to "h", 51 to "i", 52 to "j", 53 to "k",
        54 to "l", 55 to "m", 56 to "n", 57 to "o", 58 to "p", 59 to "q", 60 to "r", 61 to "s", 62 to "t", 63 to "u",
        64 to "v", 65 to "w", 66 to "x", 67 to "y", 68 to "z",
        69 to "\u0251", 70 to "\u0250", 71 to "\u0252", 72 to "\u00e6", 75 to "\u03b2", 76 to "\u0254", 77 to "\u0255",
        78 to "\u00e7", 80 to "\u0256", 81 to "\u00f0", 82 to "\u02a4", 83 to "\u0259", 85 to "\u025a", 86 to "\u025b",
        87 to "\u025c", 90 to "\u025f", 92 to "\u0261", 99 to "\u0265", 101 to "\u0268", 102 to "\u026a", 103 to "\u029d",
        110 to "\u026f", 111 to "\u0270", 112 to "\u014b", 113 to "\u0273", 114 to "\u0272", 115 to "\u0274", 116 to "\u00f8",
        118 to "\u0278", 119 to "\u03b8", 120 to "\u0153", 123 to "\u0279", 125 to "\u027e", 126 to "\u027b", 128 to "\u0281",
        129 to "\u027d", 130 to "\u0282", 131 to "\u0283", 132 to "\u0288", 133 to "\u02a7", 135 to "\u028a", 136 to "\u028b",
        138 to "\u028c", 139 to "\u0263", 140 to "\u0264", 142 to "\u03c7", 143 to "\u028e", 147 to "\u0292", 148 to "\u0294",
        156 to "\u02c8", 157 to "\u02cc", 158 to "\u02d0", 162 to "\u02b0", 164 to "\u02b2", 169 to "\u2193", 171 to "\u2192",
        172 to "\u2197", 173 to "\u2198", 177 to "\u1d7b"
    )

    /** phoneme symbol -> vocab id, plus tolerant ASCII fallbacks. */
    private val symbolToId: Map<String, Int> = buildMap {
        idToSymbol.forEach { (id, sym) -> if (sym.isNotEmpty()) put(sym, id) }
        // A plain ASCII G2P may emit these single letters; map them to the
        // IPA id the model was trained with so nothing is silently dropped.
        put("g", 92)          // ɡ
        put("\u0277", 116)    // ɤ ~ ø
        put("\u027e", 125)    // ɽ
        put("\u0278", 118)    // ɸ
    }

    /** The separator token (id 16 = space) used between words, per vocab. */
    const val SPACE_ID = 16

    /**
     * Tokenize a phoneme stream into the id array the ONNX model expects,
     * framed with the pad id on both ends. A U+0020 in the stream becomes the
     * word separator token; every other codepoint is looked up in the vocab
     * (longest-match first, so a hypothetical multi-glyph symbol still works).
     *
     * @return (ids, realTokenCount) where realTokenCount is the number of
     *         content ids between the two pad frames (used for style select);
     *         ids.length == realTokenCount + 2.
     */
    fun encode(phonemes: String): Pair<IntArray, Int> {
        val (ids, real, _) = encodeWithStats(phonemes)
        return ids to real
    }

    /**
     * Like [encode] but also reports how many stream characters had no vocab
     * entry and were dropped (a G2P/vocabulary mismatch diagnostic).
     */
    fun encodeWithStats(phonemes: String): Triple<IntArray, Int, Int> {
        val trimmed = phonemes.trim()
        val ids = mutableListOf<Int>()
        var skipped = 0
        var i = 0
        val n = trimmed.length
        while (i < n && ids.size < MAX_TOKENS) {
            val c = trimmed[i]
            if (c == ' ') {
                // collapse duplicate spaces and never start/end on a space
                if (ids.isNotEmpty() && ids.last() != SPACE_ID) {
                    ids.add(SPACE_ID)
                }
                i++
                continue
            }
            val sym = longestMatch(trimmed, i)
            val id = symbolToId[sym]
            if (id != null && id != PAD_ID) {
                ids.add(id)
                i += sym.length
            } else {
                skipped++
                i++
            }
        }
        // drop any trailing word separator (avoid [.., 16, 0])
        while (ids.isNotEmpty() && ids.last() == SPACE_ID) ids.removeAt(ids.size - 1)
        val real = ids.size
        val result = mutableListOf(PAD_ID)
        result.addAll(ids)
        result.add(PAD_ID)
        return Triple(result.toIntArray(), real, skipped)
    }

    /** Longest vocab symbol that begins the stream at [index] (usually a single
     *  codepoint; kept generic so any future multi-glyph symbol still works). */
    private fun longestMatch(stream: String, index: Int): String {
        val remaining = stream.substring(index)
        var best = remaining.first().toString()
        var bestLen = 1
        for (sym in symbolToId.keys) {
            if (sym.length > bestLen && remaining.startsWith(sym)) {
                best = sym
                bestLen = sym.length
            }
        }
        return best
    }
}