package com.example.control

/**
 * Compressed, privacy-conscious snapshot of the foreground screen.
 * Raw accessibility trees are NEVER stored or sent to the cloud;
 * only this reduced structure is passed to the AI for planning.
 */
data class ScreenElement(
    val id: Int,
    val text: String,
    val contentDescription: String = "",
    val isClickable: Boolean = false,
    val isEditable: Boolean = false,
    val centerX: Float = 0f,
    val centerY: Float = 0f
)

data class ScreenContext(
    val packageName: String = "",
    val appName: String = "",
    val visibleText: List<String> = emptyList(),
    val buttons: List<ScreenElement> = emptyList(),
    val clickableElements: List<ScreenElement> = emptyList(),
    val editableFields: List<ScreenElement> = emptyList(),
    val signature: String = "",
    val capturedAtMs: Long = System.currentTimeMillis()
) {
    /** Short LLM-ready rendering, capped to avoid prompt bloat. */
    fun toPrompt(maxItems: Int = 40): String {
        val sb = StringBuilder()
        sb.appendLine("App: $appName ($packageName)")
        val items = (buttons + clickableElements).distinctBy { it.id }.take(maxItems)
        for (e in items) {
            val label = e.text.ifBlank { e.contentDescription }.take(60)
            if (label.isBlank()) continue
            sb.append("- [${e.id}] \"$label\"")
            if (e.isEditable) sb.append(" (editable)")
            sb.appendLine()
        }
        return sb.toString().take(4000)
    }
}
