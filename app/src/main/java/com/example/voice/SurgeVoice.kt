package com.example.voice

/**
 * Which engine speaks a given [SurgeVoice].
 *
 * - [LOCAL] — Kokoro-82M running on-device through ONNX Runtime: fully offline.
 * - [NEURAL] — a cloud neural voice (Microsoft Edge neural TTS). Needs the
 *   internet; [SurgeVoice.neuralVoiceId] is the remote voice identifier.
 * - [PLATFORM] — reserved for the bare Android TextToSpeech fallback, which is
 *   never a user-selectable catalogue entry.
 */
enum class VoiceEngine { LOCAL, NEURAL, PLATFORM }

/**
 * A curated voice the user can pick. Users should never see engine-internal
 * ids; each [SurgeVoice] hides one behind a friendly name and a one-line
 * description.
 *
 * The id is persisted in settings so the chosen voice survives restart.
 */
data class SurgeVoice(
    val id: String,
    val displayName: String,
    val description: String,
    /** Kokoro voice used by the on-device engine (also the offline fallback). */
    val kokoroVoice: String,
    val langCode: String,
    val engine: VoiceEngine = VoiceEngine.LOCAL,
    /** Remote voice identifier for [VoiceEngine.NEURAL]; null for local voices. */
    val neuralVoiceId: String? = null,
    /** BCP-47 language tag used for SSML and shown in the voice list. */
    val languageTag: String = "en-US",
    val languageLabel: String = "American English",
    val feminine: Boolean = false
) {
    /** Short, honest engine/language label shown under the voice name. */
    val engineLabel: String
        get() = when (engine) {
            VoiceEngine.NEURAL -> "Neural · $languageLabel · internet"
            VoiceEngine.LOCAL -> "On-device · $languageLabel · offline"
            VoiceEngine.PLATFORM -> "System voice · $languageLabel"
        }
}

object SurgeVoices {
    /**
     * The five Microsoft Edge neural voices carried over from the JARVIS
     * reference configuration. The ids are exact — they are what the speech
     * service resolves, so they must not be "cleaned up".
     *
     * Ryan is the default assistant voice; Emily is the alternative feminine
     * assistant voice.
     */
    val NEURAL: List<SurgeVoice> = listOf(
        SurgeVoice(
            id = "RYAN",
            displayName = "Ryan",
            description = "Calm British assistant — Surge's default voice.",
            kokoroVoice = "am_fenrir",
            langCode = "b",
            engine = VoiceEngine.NEURAL,
            neuralVoiceId = "en-GB-RyanNeural",
            languageTag = "en-GB",
            languageLabel = "British English"
        ),
        SurgeVoice(
            id = "THOMAS",
            displayName = "Thomas",
            description = "Measured British narration.",
            kokoroVoice = "am_fenrir",
            langCode = "b",
            engine = VoiceEngine.NEURAL,
            neuralVoiceId = "en-GB-ThomasNeural",
            languageTag = "en-GB",
            languageLabel = "British English"
        ),
        SurgeVoice(
            id = "GUY",
            displayName = "Guy",
            description = "Clear American male delivery.",
            kokoroVoice = "am_fenrir",
            langCode = "a",
            engine = VoiceEngine.NEURAL,
            neuralVoiceId = "en-US-GuyNeural",
            languageTag = "en-US",
            languageLabel = "American English"
        ),
        SurgeVoice(
            id = "CHRISTOPHER",
            displayName = "Christopher",
            description = "Warm American male delivery.",
            kokoroVoice = "am_fenrir",
            langCode = "a",
            engine = VoiceEngine.NEURAL,
            neuralVoiceId = "en-US-ChristopherNeural",
            languageTag = "en-US",
            languageLabel = "American English"
        ),
        SurgeVoice(
            id = "EMILY",
            displayName = "Emily",
            description = "Bright Irish female assistant voice.",
            kokoroVoice = "af_heart",
            langCode = "b",
            engine = VoiceEngine.NEURAL,
            neuralVoiceId = "en-IE-EmilyNeural",
            languageTag = "en-IE",
            languageLabel = "Irish English",
            feminine = true
        )
    )

    /**
     * The on-device Kokoro voices. All are Apache-2.0 licensed audio-only
     * model files, so they may be redistributed inside Surge. Only the single
     * "Surge" voice is offered here; the Nova/Atlas/Luna/Pulse presets were
     * retired.
     */
    val LOCAL: List<SurgeVoice> = listOf(
        SurgeVoice(
            id = "SURGE",
            displayName = "Surge",
            description = "Natural and balanced — the offline Surge voice.",
            kokoroVoice = "af_heart",
            langCode = "a"
        ),
    )

    /** Everything the Voice Studio lists, neural first. */
    val ALL: List<SurgeVoice> = NEURAL + LOCAL

    /** Ryan, per the assistant spec. */
    val DEFAULT: SurgeVoice = NEURAL.first()

    fun byId(id: String?): SurgeVoice =
        ALL.firstOrNull { it.id == id?.trim()?.uppercase() } ?: DEFAULT

    fun byKokoroVoice(kokoroVoice: String): SurgeVoice? =
        ALL.firstOrNull { it.kokoroVoice == kokoroVoice }

    fun byNeuralId(neuralVoiceId: String): SurgeVoice? =
        ALL.firstOrNull { it.neuralVoiceId == neuralVoiceId }
}
