package com.example.devicecontrol

import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Compressed screen snapshot. The raw accessibility tree NEVER leaves the
 * device as-is: only this small structured summary is used — for on-device
 * matching, and (when the user asks an AI question about their screen) as
 * bounded context for the already-selected cloud provider.
 */
data class ScreenContext(
    val packageName: String,
    val activityName: String,
    val visibleText: List<String>,
    val buttons: List<String>,
    val clickables: List<String>,
    val editableFields: List<String>,
    val contentDescriptions: List<String>
) {
    /** Stable signature for change verification (package + activity + content hash). */
    fun signature(): String =
        "$packageName|$activityName|${(visibleText + buttons).hashCode()}"

    /** Compact rendering for AI context or the read-screen answer. */
    fun render(maxItems: Int = 25): String = buildString {
        appendLine("App: $packageName")
        val rows = ArrayList<String>()
        buttons.take(maxItems).forEach { rows.add("[button] $it") }
        clickables.filter { it !in buttons }.take(maxItems).forEach { rows.add("[tap] $it") }
        editableFields.take(maxItems).forEach { rows.add("[field] $it") }
        visibleText.filter { it.length in 2..120 }.distinct().take(maxItems).forEach { rows.add(it) }
        rows.take(maxItems * 2).forEach { appendLine(it) }
    }.trim()

    companion object {
        const val MAX_PER_LIST = 40

        /** Best-effort compression of a node tree; never throws. */
        fun collect(root: AccessibilityNodeInfo?, packageName: String, activityName: String): ScreenContext {
            val texts = LinkedHashSet<String>()
            val buttons = LinkedHashSet<String>()
            val clickables = LinkedHashSet<String>()
            val fields = LinkedHashSet<String>()
            val descs = LinkedHashSet<String>()
            try {
                walk(root, texts, buttons, clickables, fields, descs)
            } catch (_: Exception) {
            }
            return ScreenContext(
                packageName = packageName,
                activityName = activityName.substringAfterLast('.'),
                visibleText = texts.take(MAX_PER_LIST),
                buttons = buttons.take(MAX_PER_LIST),
                clickables = clickables.take(MAX_PER_LIST),
                editableFields = fields.take(MAX_PER_LIST),
                contentDescriptions = descs.take(MAX_PER_LIST)
            )
        }

        private fun walk(
            node: AccessibilityNodeInfo?,
            texts: LinkedHashSet<String>,
            buttons: LinkedHashSet<String>,
            clickables: LinkedHashSet<String>,
            fields: LinkedHashSet<String>,
            descs: LinkedHashSet<String>
        ) {
            if (node == null) return
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (text.length in 2..200) texts.add(text)
            if (desc.length in 2..200) descs.add(desc)
            val label = text.ifBlank { desc }
            if (node.className?.toString()?.contains("Button", true) == true && label.isNotBlank()) {
                buttons.add(label)
            }
            if (node.isClickable && label.isNotBlank()) clickables.add(label)
            if (node.isEditable || node.className?.toString()?.contains("EditText") == true) {
                // AccessibilityNodeInfo#getHintText only exists on API 26+;
                // calling it unguarded crashes on API 24-25 (our minSdk is 24).
                val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    node.hintText?.toString()
                } else null
                fields.add(if (text.isNotBlank()) text else (hint ?: "text field"))
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), texts, buttons, clickables, fields, descs)
            }
        }
    }
}
