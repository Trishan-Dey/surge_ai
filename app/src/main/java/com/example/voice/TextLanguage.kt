package com.example.voice

/**
 * Minimal script/language routing used by the TTS pipeline. Kokoro's bundled
 * voices and phonemizer are American-English, so text that is clearly in a
 * non-Latin script (or dominated by non-English words) must never be fed to
 * the English pipeline - it is routed to the platform engine instead.
 */
object TextLanguage {

    private val NON_LATIN = Regex(
        "[\\u0900-\\u097F\\u0400-\\u04FF\\u0600-\\u06FF\\u4E00-\\u9FFF\\u3040-\\u30FF" +
            "\\uAC00-\\uD7AF\\u0590-\\u05FF\\u0E00-\\u0E7F\\u0E80-\\u0EFF\\u0F00-\\u0FFF" +
            "\\u10A0-\\u10FF\\u0370-\\u03FF]"
    )
    private val LATIN_LETTER = Regex("[A-Za-z]")
    private val WORD = Regex("[A-Za-z]{2,}")

    private val ENGLISH_WORDS = setOf(
        "the", "a", "an", "and", "of", "to", "is", "are", "was", "were", "be", "been", "being",
        "that", "this", "these", "those", "for", "with", "on", "in", "at", "by", "from",
        "it", "as", "not", "or", "but", "if", "then", "than", "you", "your", "yours",
        "we", "our", "ours", "they", "their", "them", "he", "she", "his", "her",
        "about", "please", "can", "could", "will", "would", "should", "shall", "may",
        "have", "has", "had", "its", "also", "more", "most", "which", "all",
        "one", "two", "three", "four", "five", "first", "there", "here",
        "when", "what", "why", "how", "where", "who", "yes", "no", "okay",
        "help", "make", "get", "use", "used", "using", "say", "said", "see", "like",
        "very", "just", "only", "so", "too", "now", "over", "under", "do", "does", "did",
        "was", "important", "something", "because", "such", "each", "both", "many", "some",
        "same", "can", "example", "if", "after", "before"
    )

    // Common high-frequency function words in western European languages.
    // Presence flags short Latin-script text that must NOT go to the English
    // phonemizer (e.g. "Je ne sais pas").
    private val NON_ENGLISH_WORDS = setOf(
        "la", "le", "les", "un", "une", "des", "de", "du", "au", "aux", "vous", "nous",
        "je", "tu", "il", "elle", "suis", "est", "sont", "avec", "pour", "dans", "sur",
        "ne", "pas", "que", "qui", "das", "der", "die", "und", "ich", "nicht", "mit",
        "sehr", "ein", "eine", "ist", "auch", "noch", "el", "los", "las", "una", "del",
        "con", "por", "muy", "mas", "para", "se", "é", "mais", "très", "do", "da", "em",
        "uma", "são", "och", "är", "men", "har", "att", "ett", "på", "för"
    )

    private fun EnglishScore(text: String): Pair<Int, Int> {
        val words = WORD.findAll(text).map { it.value.lowercase() }.toList()
        if (words.isEmpty()) return 0 to 0
        val en = words.count { it in ENGLISH_WORDS }
        val foreign = words.count { it in NON_ENGLISH_WORDS }
        return en to foreign
    }

    /** True when [text] should be spoken by the English Kokoro pipeline. */
    fun looksEnglish(text: String): Boolean {
        val nonLatin = text.length - text.replace(NON_LATIN, "").length
        val latin = text.length - text.replace(LATIN_LETTER, "").length
        if (latin + nonLatin == 0) return true
        if (nonLatin > latin * 0.34) return false
        val words = WORD.findAll(text).map { it.value }.toList()
        if (words.isEmpty()) return true
        val (en, foreign) = EnglishScore(text)
        val ratio = en.toDouble() / words.size
        if (ratio >= 0.25) return true
        if (words.size < 8) return foreign * 2 < words.size
        return false
    }
}