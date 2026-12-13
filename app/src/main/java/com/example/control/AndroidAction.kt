package com.example.control

/**
 * Controlled action vocabulary for Surge Android control.
 * The AI may ONLY emit these actions — never arbitrary code.
 */
sealed interface AndroidAction {
    data class OpenApp(val target: String) : AndroidAction
    data class Click(val target: String) : AndroidAction
    data class TypeText(val text: String, val target: String? = null) : AndroidAction
    data class Scroll(val direction: Direction = Direction.DOWN) : AndroidAction {
        enum class Direction { UP, DOWN, LEFT, RIGHT }
    }
    data class Swipe(
        val startX: Float, val startY: Float,
        val endX: Float, val endY: Float,
        val durationMs: Long = 300L
    ) : AndroidAction
    data object PressBack : AndroidAction
    data object PressHome : AndroidAction
    data object ReadScreen : AndroidAction
    data class Wait(val millis: Long = 800L) : AndroidAction
    data object Finish : AndroidAction
    /** Consequential action staged for user confirmation, never auto-executed. */
    data class Confirm(val summary: String) : AndroidAction
}

data class ActionResult(
    val success: Boolean,
    val action: AndroidAction,
    val message: String,
    val screenChanged: Boolean = false,
    val error: String? = null
)
