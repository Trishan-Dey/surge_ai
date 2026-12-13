package com.example.control

/**
 * Validation + safety gate for every Android action.
 * All models (cloud or local) go through the same validator.
 */
object ActionValidator {

    private val consequentialKeywords = listOf(
        "send", "buy", "purchase", "pay", "delete", "uninstall",
        "install", "post", "share", "transfer"
    )

    fun validate(action: AndroidAction): Result<AndroidAction> = when (action) {
        is AndroidAction.OpenApp ->
            if (action.target.isBlank()) failure("App name is blank")
            else success(action)
        is AndroidAction.Click ->
            if (action.target.isBlank()) failure("Click target is blank")
            else success(action)
        is AndroidAction.TypeText ->
            if (action.text.length > 2000) failure("Text too long")
            else success(action)
        is AndroidAction.Swipe -> {
            val coords = listOf(action.startX, action.startY, action.endX, action.endY)
            if (coords.any { it.isNaN() || it < 0f || it > 1.5f }) failure("Swipe coordinates out of range")
            else success(action)
        }
        is AndroidAction.Wait ->
            success(action.copy(millis = action.millis.coerceIn(100L, 5000L)))
        else -> success(action)
    }

    /** True when the user's request needs explicit confirmation first. */
    fun needsConfirmation(userText: String): Boolean {
        val t = userText.lowercase()
        return consequentialKeywords.any { it in t }
    }

    private fun success(a: AndroidAction) = Result.success(a)
    private fun failure(msg: String): Result<AndroidAction> =
        Result.failure(IllegalArgumentException(msg))
}
