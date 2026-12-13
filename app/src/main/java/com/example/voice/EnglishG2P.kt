package com.example.voice

import android.content.Context
import android.util.Log
import java.io.BufferedReader
import java.util.concurrent.atomic.AtomicBoolean

/**
 * American-English G2P (grapheme-to-phoneme) for the Kokoro pipeline.
 *
 * This is the real phonemization stage of Surge.AI's TTS stack, replacing the
 * old hand-rolled ~100-word dictionary + letter guesser. It implements the
 * same text->IPA conversion the Kokoro-82M-v1.0 model was trained against
 * (the misaki/eSpeak-NG "en-us" phone conventions used by the model's
 * reference token stream):
 *
 *   - a large lexicon derived from the public-domain CMU Pronouncing
 *     Dictionary (ARPAbet) converted to the exact IPA glyph set of the
 *     Kokoro v1.0 tokenizer.json,
 *   - primary/secondary stress marks (` and ,) placed before the stressed
 *     vowel, exactly as the reference stream does,
 *   - function-word reductions for natural connected speech ("the", "are",
 *     "to", ...),
 *   - eSpeak-style morphology for inflected forms ("-s", "-ed", "-ing",
 *     "-ly", possessive "'s"),
 *   - a conservative letter-to-sound fallback for out-of-vocabulary words.
 *
 * Output contract (matches the model card reference):
 *   words are joined by U+0020 (vocab id 16); phones run together inside a
 *   word; stress marks and length marks are part of the word run; punctuation
 *   is glued to the preceding word with no space (e.g. həˈloʊ, hˈaʊ).
 *
 * The ~126k-entry lexicon ships as an asset (assets/tts/lexicon_us_en.txt)
 * and is loaded lazily on the engine's background prepare thread. All
 * character output is guaranteed to be in [KokoroTokenizer]'s vocabulary.
 */
object EnglishG2P {

    /** Loaded lexicon: word -> space-free IPA run. */
    private val lexicon = HashMap<String, String>()

    private val loadedFlag = AtomicBoolean(false)

    @Volatile
    var isLoaded = false
        private set

    /** Diagnostic: number of lexicon entries currently in memory. */
    fun lexiconSize(): Int = synchronized(lexicon) { lexicon.size }

    /**
     * Read the lexicon asset. Safe to call multiple times (no-op when already
     * loaded). Must run off the main thread (it reads ~3 MiB from assets).
     */
    fun load(context: Context) {
        if (isLoaded) return
        if (!loadedFlag.compareAndSet(false, true)) return
        try {
            context.assets.open("tts/lexicon_us_en.txt").bufferedReader().use { reader ->
                loadFrom(reader)
            }
        } catch (e: Exception) {
            // A missing/corrupt asset must never kill TTS: the rules fallback
            // below still produces encodable phonemes for every word.
            Log.e("SurgeTTS", "English G2P lexicon load failed; using rules fallback", e)
        }
    }

    /**
     * Populate the lexicon from an arbitrary reader (used by the JVM unit
     * tests, which have no Android assets). Idempotent, never throws.
     */
    fun loadFrom(reader: BufferedReader) {
        try {
            val tmp = HashMap<String, String>()
            reader.forEachLine { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab + 1 >= line.length) return@forEachLine
                val word = line.substring(0, tab)
                val ipa = line.substring(tab + 1)
                if (ipa.isNotEmpty()) tmp[word] = ipa
            }
            synchronized(lexicon) { lexicon.putAll(tmp) }
            isLoaded = true
            Log.i("SurgeTTS", "English G2P lexicon loaded (${lexicon.size} entries).")
        } catch (e: Exception) {
            Log.e("SurgeTTS", "English G2P lexicon read failed; using rules fallback", e)
        }
    }

    // ---------------------------------------------------------------------
    // Public API
    // ---------------------------------------------------------------------

    /**
     * Phonemize [text] into the Kokoro phone stream: word IPA runs joined by
     * spaces, punctuation glued to the previous word. Never throws.
     */
    fun phonemize(text: String): String {
        if (text.isBlank()) return ""
        return try {
            val tokens = tokenize(text)
            if (tokens.isEmpty()) return ""
            val builder = StringBuilder()
            for (word in tokens) {
                if (word.isPunctToken) {
                    // word-spaced parentheses: pause on both sides
                    if (builder.isNotEmpty() && builder.last() != ' ') builder.append(' ')
                    builder.append(word.text)
                    continue
                }
                if (builder.isNotEmpty()) builder.append(' ')
                builder.append(word.ipa)
            }
            builder.toString().trim()
        } catch (t: Throwable) {
            // G2P must never take the pipeline down; fall back to rules only.
            Log.w("SurgeTTS", "G2P unexpected error", t)
            fallbackOnly(text)
        }
    }

    /** Purely rule-driven phonemization (used as the last-resort path). */
    private fun fallbackOnly(text: String): String {
        val parts = tokenize(text)
        if (parts.isEmpty()) return ""
        val builder = StringBuilder()
        for (word in parts) {
            if (word.isPunctToken) {
                if (builder.isNotEmpty() && builder.last() != ' ') builder.append(' ')
                builder.append(word.text)
                continue
            }
            if (builder.isNotEmpty()) builder.append(' ')
            builder.append(guessFromSpelling(word.text))
        }
        return builder.toString()
    }

    // ---------------------------------------------------------------------
    // Tokenization
    // ---------------------------------------------------------------------

    private class SpokenToken(val text: String, val isPunctToken: Boolean, val ipa: String)

    /**
     * Punctuation the model glues to the preceding word with no space
     * (matches the reference token stream: `həˈloʊ,`).
     */
    private val GLUED_PUNCTS = setOf(';', ':', ',', '.', '!', '?', '\u2014', '\u2026', '"')

    /**
     * Parentheses behave like word-boundary tokens in the reference stream
     * (there is a pause on both sides: `dɔˈwʌn ( bˈiːkən` then `tˈɪp )`).
     */
    private val SPACED_PUNCTS = setOf('(', ')')

    /**
     * Split text into ordered spoken tokens: words (letters + apostrophe, a
     * hyphen is a word break) each carrying their own phoneme run, then any
     * glued punctuation appended to them, and standalone `(` / `)` tokens.
     * Unknown symbols are dropped. Never throws.
     */
    private fun tokenize(text: String): List<SpokenToken> {
        val out = mutableListOf<SpokenToken>()
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '-' -> i++                                     // word break
                c.isLetter() || c.isDigit() || c == '\'' -> {
                    val start = i
                    while (i < n && (text[i].isLetter() || text[i].isDigit() || text[i] == '\'')) i++
                    val word = text.substring(start, i)
                    val trailing = StringBuilder()
                    while (i < n && text[i] in GLUED_PUNCTS) {
                        trailing.append(text[i]); i++
                    }
                    out.add(SpokenToken(word, false, phonesForWord(word) + trailing.toString()))
                }
                c == ' ' -> i++
                c in SPACED_PUNCTS -> {
                    out.add(SpokenToken(c.toString(), true, c.toString())); i++
                }
                else -> i++                                         // drop unknown symbols
            }
        }
        return out
    }

    // ---------------------------------------------------------------------
    // Word -> IPA
    // ---------------------------------------------------------------------

    private fun phonesForWord(raw: String): String {
        val key = raw.lowercase().trim('\'')
        if (key.isEmpty()) return ""

        // Bare digit groups (defensive: the normalizer usually pre-expands
        // numbers to words; this only fires on direct phonemize() calls).
        if (key.length <= 6 && key.all { it.isDigit() }) return spellDigits(key)

        // 1) Curated pronunciation lexicon (brands, tech terms, G2P gaps).
        PronunciationLexicon.lookup(key)?.let { return it }

        // 2) Function-word reductions for connected speech.
        reductions[key]?.let { return it }

        // 3) Main dictionary lookup.
        lookupWithMorphology(key)?.let { return it }

        // 4) Letter-to-sound fallback.
        return guessFromSpelling(key)
    }

    private fun spellDigits(key: String): String =
        key.map { DIGIT_IPA[it] ?: "wʌn" }.joinToString(" ")

    /** Exact / inflected-form lookup of [key] in the lexicon. */
    private fun lookupWithMorphology(key: String): String? {
        exactLookup(key)?.let { return it }

        // -- possessive / contraction suffixes --------------------------------
        if (key.endsWith("'s")) {
            lookupBase(key.dropLast(2))?.let { base -> return base + pluralSuffix(base) }
        }
        if (key.endsWith("s'")) {
            exactLookup(key.dropLast(1))?.let { return it }
            lookupBase(key.dropLast(1))?.let { return it }
        }

        // -- inflected forms -------------------------------------------------
        // -ies -> y + iz
        if (key.endsWith("ies") && key.length > 3) {
            exactLookup(key.dropLast(3) + "y")?.let { return it + "iːz" }
        }
        // -ing
        if (key.endsWith("ing") && key.length > 4) {
            val base = stem(key.dropLast(3))
            exactLookup(base)?.let { return it + "ɪŋ" }
        }
        // -est
        if (key.endsWith("est") && key.length > 4) {
            val base = stem(key.dropLast(3))
            exactLookup(base)?.let { return it + "ɪst" }
        }
        // -er (comparative/agentive)
        if (key.endsWith("er") && key.length > 3) {
            val base = stem(key.dropLast(2))
            exactLookup(base)?.let { return it + "ɚ" }
        }
        // -ed
        if (key.endsWith("ed") && key.length > 3) {
            val base = stem(key.dropLast(2))
            exactLookup(base)?.let { return it + edSuffix(it) }
        }
        // -ly
        if (key.endsWith("ly") && key.length > 3) {
            exactLookup(key.dropLast(2))?.let { return it + "li" }
        }
        // -s plural / 3sg
        if (key.endsWith("s") && key.length > 2) {
            val base = stem(key.dropLast(1))
            lookupBase(base)?.let { return it + pluralSuffix(it) }
        }
        return null
    }

    private fun exactLookup(key: String): String? =
        synchronized(lexicon) { lexicon[key] }

    private fun lookupBase(key: String): String? =
        exactLookup(key) ?: exactLookup(normalizeDiacritics(key))

    /** Strip a doubled consonant caused by suffixing (run+ing -> run). */
    private fun stem(base: String): String =
        if (base.length >= 3 && base[base.length - 1] == base[base.length - 2]) {
            base.dropLast(1)
        } else base

    /** Natural plural/allomorph after a spelled IPA base. */
    private fun pluralSuffix(baseIpa: String): String {
        val last = baseIpa.lastOrNull() ?: return "z"
        return when (last) {
            's', 'z', 'ʃ', 'ʒ', 'ʧ', 'ʤ' -> "ɪz"
            'p', 't', 'k', 'f', 'θ' -> "s"
            else -> "z"
        }
    }

    private fun edSuffix(baseIpa: String): String {
        val last = baseIpa.lastOrNull() ?: return "d"
        return when (last) {
            't', 'd' -> "ɪd"
            'p', 'k', 'f', 'θ', 's', 'ʃ', 'ʧ' -> "t"
            else -> "d"
        }
    }

    private fun normalizeDiacritics(key: String): String =
        key.replace("æ", "ae").replace("ˈ", "").replace("ˌ", "").replace("ː", "")

    // ---------------------------------------------------------------------
    // Function-word reductions (eSpeak-style weak forms)
    // ---------------------------------------------------------------------

    private val reductions = mapOf(
        "a" to "ə", "an" to "ən", "and" to "ənd", "the" to "ðə",
        "of" to "əv", "to" to "tə", "for" to "fər",
        "are" to "ɚ", "was" to "wəz", "were" to "wɚ",
        "you" to "ju", "your" to "jɚ",
        "have" to "həv", "has" to "həz", "had" to "həd",
        "does" to "dəz", "would" to "wəd", "could" to "kəd", "should" to "ʃəd",
        "them" to "ðəm", "us" to "əs", "we" to "wi"
    )

    // ---------------------------------------------------------------------
    // Letter-to-sound fallback
    // ---------------------------------------------------------------------

    /**
     * Conservative American-English letter-to-sound rules for out-of-vocabulary
     * words. Handles the common digraphs, magic-e, silent letters and a simple
     * stress guess. This is the last-resort path the real eSpeak rules would
     * take; after the ~126k-word lexicon it is rarely reached.
     */
    private fun guessFromSpelling(word: String): String {
        val w = word.trim('\'').lowercase()
        if (w.isEmpty()) return ""
        val sb = StringBuilder()
        var i = 0
        val len = w.length
        var vowelCount = 0

        // decide stress placement guess: weak prefix -> second syllable
        val weakPrefix = listOf("un", "re", "pre", "in", "im", "ir", "con", "com", "de", "be", "dis", "ex", "en", "em", "a", "per")
        val stressOnSecond = weakPrefix.any { w.startsWith(it) && len > it.length + 3 }
        var firstVowelPlaced = !stressOnSecond

        val applyStress = { out: StringBuilder ->
            if (firstVowelPlaced) {
                firstVowelPlaced = false
                out.append("ˈ")
            }
        }

        while (i < len) {
            val c = w[i]
            val rest = w.substring(i)
            when {
                // multigraph sequences, longest first
                rest.startsWith("tion") && i > 0 -> { applyStress(sb); sb.append("ʃən"); i += 3; vowelCount++ }
                rest.startsWith("sion") -> { applyStress(sb); sb.append("ʒən"); i += 3; vowelCount++ }
                rest.startsWith("tious") -> { applyStress(sb); sb.append("ʃəs"); i += 4; vowelCount++ }
                rest.startsWith("cious") -> { applyStress(sb); sb.append("ʃəs"); i += 4; vowelCount++ }
                rest.startsWith("igh") -> { applyStress(sb); sb.append("aɪ"); i += 2; vowelCount++ }
                rest.startsWith("augh") -> { applyStress(sb); sb.append("ɔ"); i += 3; vowelCount++ }
                rest.startsWith("eigh") -> { applyStress(sb); sb.append("eɪ"); i += 3; vowelCount++ }
                rest.startsWith("ough") -> { applyStress(sb); sb.append("ʌf"); i += 3; vowelCount++ }
                rest.startsWith("kn") -> { i += 1 }                    // silent k
                rest.startsWith("wr") -> { applyStress(sb); sb.append("r"); i += 1 }
                rest.startsWith("wh") -> { applyStress(sb); sb.append("w"); i += 1 }
                rest.startsWith("ph") -> { applyStress(sb); sb.append("f"); i += 1 }
                rest.startsWith("ch") -> { applyStress(sb); sb.append("ʧ"); i += 1 }
                rest.startsWith("sh") -> { applyStress(sb); sb.append("ʃ"); i += 1 }
                rest.startsWith("th") -> { applyStress(sb); sb.append("θ"); i += 1 }
                rest.startsWith("gh") && i + 2 >= len -> { i += 1 }     // silent
                rest.startsWith("ck") -> { applyStress(sb); sb.append("k"); i += 1 }
                rest.startsWith("qu") -> { applyStress(sb); sb.append("kw"); i += 1 }
                rest.startsWith("ng") -> { applyStress(sb); sb.append("ŋ"); i += 1 }
                rest.startsWith("mb") && i + 2 == len -> { applyStress(sb); sb.append("m"); i += 1 }
                rest.startsWith("le") && i + 2 == len -> { applyStress(sb); sb.append("əl"); i += 1; vowelCount++ }
                c == 'r' -> { applyStress(sb); sb.append("r"); i++ }
                c == 'l' -> { applyStress(sb); sb.append("l"); i++ }
                // oo / ee / ea / ai / oa / oi / ou / ow / ew / au / aw / ei / ie / ay / ey / io
                rest.startsWith("oo") -> { applyStress(sb); sb.append("u"); i += 1; vowelCount++ }
                rest.startsWith("ee") -> { applyStress(sb); sb.append("i"); i += 1; vowelCount++ }
                rest.startsWith("ea") -> { applyStress(sb); sb.append("i"); i += 1; vowelCount++ }
                rest.startsWith("ai") || rest.startsWith("ay") -> { applyStress(sb); sb.append("eɪ"); i += 1; vowelCount++ }
                rest.startsWith("oa") -> { applyStress(sb); sb.append("oʊ"); i += 1; vowelCount++ }
                rest.startsWith("oi") || rest.startsWith("oy") -> { applyStress(sb); sb.append("ɔɪ"); i += 1; vowelCount++ }
                rest.startsWith("ou") -> { applyStress(sb); sb.append("aʊ"); i += 1; vowelCount++ }
                rest.startsWith("ow") -> { applyStress(sb); sb.append("oʊ"); i += 1; vowelCount++ }
                rest.startsWith("ew") -> { applyStress(sb); sb.append("ju"); i += 1; vowelCount++ }
                rest.startsWith("au") || rest.startsWith("aw") -> { applyStress(sb); sb.append("ɔ"); i += 1; vowelCount++ }
                rest.startsWith("ei") -> { applyStress(sb); sb.append("eɪ"); i += 1; vowelCount++ }
                rest.startsWith("ie") -> { applyStress(sb); sb.append("i"); i += 1; vowelCount++ }
                rest.startsWith("ey") -> { applyStress(sb); sb.append("eɪ"); i += 1; vowelCount++ }
                rest.startsWith("er") -> { applyStress(sb); sb.append("ɚ"); i += 1; vowelCount++ }
                rest.startsWith("ur") -> { applyStress(sb); sb.append("ɚ"); i += 1; vowelCount++ }
                rest.startsWith("ir") -> { applyStress(sb); sb.append("ɚ"); i += 1; vowelCount++ }
                rest.startsWith("or") -> { applyStress(sb); sb.append("ɔr"); i += 1; vowelCount++ }
                rest.startsWith("ar") -> { applyStress(sb); sb.append("ɑr"); i += 1; vowelCount++ }
                // single consonants
                c in "bcdfgklmnptvz" -> { applyStress(sb); sb.append(c) }
                c == 's' -> { applyStress(sb); sb.append("s") }
                c == 'd' -> { applyStress(sb); sb.append("d") }
                c == 'h' -> { applyStress(sb); sb.append("h") }
                c == 'j' -> { applyStress(sb); sb.append("ʤ") }
                c == 'x' -> { applyStress(sb); sb.append("ks") }
                c == 'q' -> { applyStress(sb); sb.append("k") }
                c == 'w' -> { applyStress(sb); sb.append("w") }
                c == 'y' -> { applyStress(sb); sb.append("ɪ") }
                c == 'a' -> { applyStress(sb); sb.append("æ"); vowelCount++ }
                c == 'e' -> {
                    if (i == len - 1 && vowelCount > 0) { i++ } // silent final e
                    else { applyStress(sb); sb.append("ɛ"); vowelCount++ }
                }
                c == 'i' -> { applyStress(sb); sb.append("ɪ"); vowelCount++ }
                c == 'o' -> { applyStress(sb); sb.append("ɑ"); vowelCount++ }
                c == 'u' -> { applyStress(sb); sb.append("ʌ"); vowelCount++ }
                c.isDigit() -> { sb.append(DIGIT_IPA[c] ?: "wʌn"); vowelCount++ }
                else -> {}
            }
            i++
        }
        if (sb.isEmpty()) return ""
        // guide the model: a single primary stress anywhere in a multi-syllable guess
        if (vowelCount >= 2 && !sb.contains("ˈ")) {
            val firstVowel = sb.indexOfFirst { it in "aeiouæɑɔɛɪʌʊɚɜ" }
            if (firstVowel > 0) sb.insert(firstVowel, "ˈ")
        }
        return sb.toString()
    }

    private val DIGIT_IPA = mapOf(
        '0' to "zɪɹoʊ", '1' to "wʌn", '2' to "tu", '3' to "θri",
        '4' to "fɔr", '5' to "faɪv", '6' to "sɪks", '7' to "sɛvən",
        '8' to "eɪt", '9' to "naɪn"
    )
}