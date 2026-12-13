package com.example.creative

/**
 * Unified creative-generation abstraction so image + video share
 * prompt handling, loading/error states, result storage and chat wiring.
 */
sealed interface CreativeRequest {
    data class Image(
        val prompt: String,
        val width: Int = 1024,
        val height: Int = 1024,
        val seed: Int? = null,
        val model: String? = null
    ) : CreativeRequest

    data class Video(
        val prompt: String,
        val durationSec: Int = 5,
        val width: Int = 1280,
        val height: Int = 720
    ) : CreativeRequest
}

sealed interface CreativeResult {
    data class ImageReady(val filePath: String) : CreativeResult
    data class VideoReady(val filePath: String) : CreativeResult
    data class Progress(val fraction: Float, val status: String) : CreativeResult
    data class Failed(val message: String) : CreativeResult
}

/** Natural-language detectors shared by chat routing. */
fun matchVideoGenerationPrompt(text: String): String? {
    val m = Regex(
        "^(?:please\\s+)?(?:generate|create|make|turn(?:\\s+that|\\s+this)?(?:\\s+into)?)\\s+(?:an?|the)?\\s*(?:short\\s+|cinematic\\s+)?(?:video|animation|clip|movie)\\s*(?:of|about|showing|depicting|from)?\\s*(.*)$",
        RegexOption.IGNORE_CASE
    ).find(text.trim()) ?: return null
    val desc = m.groupValues[1].trim().trimEnd('.')
    if (desc.isBlank()) return null
    // Avoid misfiring on "video settings" style device questions.
    if (desc.length < 3) return null
    return desc
}
