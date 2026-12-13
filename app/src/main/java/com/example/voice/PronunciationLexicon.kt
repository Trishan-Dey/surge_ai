package com.example.voice

/**
 * Controlled pronunciation lexicon: `word -> intended phoneme stream`.
 *
 * Consulted ONLY during TTS preprocessing - never by the UI and never by the
 * AI response pipeline. Entries override the dictionary-driven G2P for brand
 * names and technical terms the phonemizer would otherwise mispronounce. Add
 * new overrides here rather than in text-handling code so pronunciation stays
 * auditable in one place.
 *
 * Phone runs follow the American English convention Kokoro-82M-v1.0 was
 * trained on (the same conventions the CMUdict-derived lexicon uses):
 *   - rhotic `ɹ`, NURSE as `ɚ`, GOAT as `oʊ`, FACE as `eɪ`,
 *   - long vowels carry `ː` (`iː`, `uː`, `ɔː`), AA stays short `ɑ`,
 *   - primary `ˈ` and secondary `ˌ` stress precede the stressed vowel.
 * Every value uses only glyphs present in the tokenizer vocabulary so no
 * symbol is dropped at encoding time.
 */
object PronunciationLexicon {

    /** word -> space-free phoneme stream (symbols are the tokenizer's). */
    val entries: Map<String, String> = buildMap {
        // Product / brand
        put("surge", "sˈɚʤ")
        put("kokoro", "koʊkˈoʊɹoʊ")
        put("android", "ˈændɹɔɪd")
        put("google", "ɡˈuːɡəl")
        put("openai", "ˌoʊpənˈeɪ")
        put("chatgpt", "ʧætʤiːpiːtiː")
        put("gemini", "ʤˈɛmɪniː")
        put("assistant", "əsˈɪstənt")
        put("ai", "ˌeɪˈaɪ")

        // Tech terms a phonemizer gets wrong
        put("api", "ˌeɪpiːˈaɪ")
        put("gpt", "ˌʤiːpiːˈtiː")
        put("url", "ˌjuːɑɹˈɛl")
        put("http", "ˌeɪʧtiːtiːˈpiː")
        put("https", "ˌeɪʧtiːtiːpiːˈɛs")
        put("app", "ˈæp")
        put("email", "ˈiːmeɪl")
        put("celsius", "sˈɛlsiːəs")
        put("fahrenheit", "fˈærənhaɪt")
        put("kilometer", "kɪlˈɑmətɚ")
        put("github", "ɡˈɪthʌb")

        // Platform / product names usually absent from general dictionaries
        put("covid", "kˈoʊvɪd")
        put("kindle", "kˈɪndəl")
        put("spotify", "spˈɑtɪfaɪ")
        put("youtube", "jˈuːtjuːb")
        put("instagram", "ˈɪnstəɡræm")
        put("whatsapp", "wˈʌtsæp")

        // Connectivity / device terms users dictate to Surge control
        put("wifi", "wˈaɪfaɪ")
        put("wi-fi", "wˈaɪfaɪ")
        put("bluetooth", "blˈuːtuːθ")
        put("hotspot", "hˈɑtspɑt")
        put("airplane", "ˈɛɹpleɪn")
    }

    fun lookup(word: String): String? =
        entries[word.lowercase().trim('\'', '.', ',', '!', '?', ';', ':')]
}