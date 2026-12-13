package com.example.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Surge Android Control's eyes and hands.
 *
 * Clean-room implementation for Surge: only operates after the user
 * explicitly enables it in system Settings. Never auto-enables.
 * Compresses the accessibility tree into [ScreenContext] — raw trees
 * are never stored or uploaded.
 */
class SurgeAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: SurgeAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun isAvailable(): Boolean = instance != null

    fun readScreen(maxNodes: Int = 200): ScreenContext {
        val root = rootInActiveWindow ?: return ScreenContext()
        return try {
            val elements = ArrayList<ScreenElement>()
            val texts = ArrayList<String>()
            collect(root, elements, texts, maxNodes, intArrayOf(0))
            val pkg = root.packageName?.toString().orEmpty()
            ScreenContext(
                packageName = pkg,
                appName = appNameFor(pkg),
                visibleText = texts.distinct().take(80),
                buttons = elements.filter { it.isClickable }.take(60),
                clickableElements = elements.filter { it.isClickable }.take(60),
                editableFields = elements.filter { it.isEditable }.take(20),
                signature = signatureOf(elements)
            )
        } finally {
            root.recycle()
        }
    }

    private fun collect(
        node: AccessibilityNodeInfo,
        out: MutableList<ScreenElement>,
        texts: MutableList<String>,
        max: Int,
        counter: IntArray
    ) {
        if (counter[0] >= max) return
        counter[0]++
        val text = node.text?.toString().orEmpty()
        val desc = node.contentDescription?.toString().orEmpty()
        if (text.isNotBlank()) texts.add(text.take(120))
        val clickable = node.isClickable
        val editable = node.isEditable || node.className?.toString()?.contains("EditText") == true
        if ((clickable || editable || text.isNotBlank()) && out.size < max) {
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            out.add(
                ScreenElement(
                    id = out.size,
                    text = text,
                    contentDescription = desc,
                    isClickable = clickable,
                    isEditable = editable,
                    centerX = bounds.exactCenterX(),
                    centerY = bounds.exactCenterY()
                )
            )
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child ->
                try { collect(child, out, texts, max, counter) } finally { child.recycle() }
            }
        }
    }

    private fun appNameFor(pkg: String): String = try {
        val info = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(info)?.toString() ?: pkg
    } catch (_: Exception) { pkg }

    private fun signatureOf(elements: List<ScreenElement>): String {
        var h = 0
        for (e in elements) h = h * 31 + (e.text + e.contentDescription + e.isClickable).hashCode()
        return h.toString(16)
    }

    // --- Actuation (all validated before dispatch) ---

    fun openApp(target: String): Boolean = try {
        val intent = packageManager.getLaunchIntentForPackage(resolvePackage(target))
            ?: packageManager.getLaunchIntentForPackage(target)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        true
    } catch (_: Exception) { false }

    private fun resolvePackage(target: String): String = when (target.lowercase()) {
        "settings" -> "com.android.settings"
        "youtube" -> "com.google.android.youtube"
        "chrome" -> "com.android.chrome"
        "gmail" -> "com.google.android.gm"
        "maps" -> "com.google.android.apps.maps"
        else -> target
    }

    fun clickOnScreen(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        var ok = false
        val latch = java.util.concurrent.CountDownLatch(1)
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { ok = true; latch.countDown() }
            override fun onCancelled(g: GestureDescription?) { latch.countDown() }
        }, null)
        latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
        return ok
    }

    fun clickFirstMatch(label: String): Boolean {
        val root = rootInActiveWindow ?: return false
        return try {
            val nodes = root.findAccessibilityNodeInfosByText(label)
            val node = nodes.firstOrNull { it.isClickable } ?: nodes.firstOrNull()
            var ok = false
            if (node != null) {
                ok = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (!ok) {
                    val bounds = android.graphics.Rect()
                    node.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty) ok = clickOnScreen(bounds.exactCenterX(), bounds.exactCenterY())
                }
            }
            nodes.forEach { it.recycle() }
            ok
        } finally { root.recycle() }
    }

    fun typeInFocused(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        return try {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            focused?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) ?: false
        } finally { root.recycle() }
    }

    fun pressBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun pressHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    fun scroll(direction: AndroidAction.Scroll.Direction): Boolean {
        val root = rootInActiveWindow ?: return false
        return try {
            val scrollable = findScrollable(root)
            val action = when (direction) {
                AndroidAction.Scroll.Direction.UP,
                AndroidAction.Scroll.Direction.LEFT -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            }
            scrollable?.performAction(action) ?: false
        } finally { root.recycle() }
    }

    private fun findScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findScrollable(child)
            if (found != null) return found
            child.recycle()
        }
        return null
    }
}
