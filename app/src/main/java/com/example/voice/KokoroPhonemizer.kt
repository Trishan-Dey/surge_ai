package com.example.voice

/**
 * English-text to phoneme conversion for the local Kokoro TTS engine.
 *
 * This is now a thin facade over [EnglishG2P], the real dictionary-driven
 * phonemizer of the Surge.AI pipeline. [EnglishG2P] converts text to the
 * exact IPA glyph set used by Kokoro-82M-v1.0's tokenizer (the misaki/
 * eSpeak-NG American English phone conventions), using a ~126k-entry lexicon
 * derived from the public-domain CMU Pronouncing Dictionary plus eSpeak-style
 * inflected-form and letter-to-sound fallbacks.
 *
 * The previous hand-rolled dictionary (~100 common words) and naive
 * letter-guesser are gone; [EnglishG2P.phonemize] always produces a tokenizer
 * encodable phone stream for any input, never throwing.
 *
 * Kept as a separate object so every existing caller (engine chunking loop,
 * diagnostics, tests) keeps working unchanged behind one stable API.
 */
object KokoroPhonemizer {

    /** Convert a spoken chunk into a space-separated phoneme token sequence
     *  (word runs joined by spaces, punctuation glued to the previous word). */
    fun phonemize(text: String): String = EnglishG2P.phonemize(text)

    /** Number of dictionary entries backing the G2P (diagnostics). */
    fun lexiconSize(): Int = EnglishG2P.lexiconSize()

    /** True once the lexicon asset has been loaded. */
    fun isLoaded(): Boolean = EnglishG2P.isLoaded
}