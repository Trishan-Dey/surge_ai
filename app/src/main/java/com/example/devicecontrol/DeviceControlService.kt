package com.example.devicecontrol

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay

/**
 * Surge's device-control backend. Declared DISABLED by default — Android only
 * binds it after the user explicitly enables Surge in system Accessibility
 * settings, and Surge's own Settings toggle gates every request on top.
 *
 * All execution happens on the main thread (node trees are main-affine); the
 * engine calls in from a Main-dispatcher coroutine.
 */
class DeviceControlService : AccessibilityService() {

    @Volatile private var lastScreen: ScreenContext? = null

    override fun onServiceConnected() {
        instance = this
        DeviceControlState.updateServiceBound(true)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        DeviceControlState.updateServiceBound(false)
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val root = rootInActiveWindow ?: return
        val pkg = event.packageName?.toString() ?: packageName
        lastScreen = ScreenContext.collect(root, pkg, event.className?.toString().orEmpty())
        DeviceControlState.updateScreen(lastScreen)
    }

    override fun onInterrupt() {}

    fun currentScreen(): ScreenContext? {
        val root = rootInActiveWindow ?: return lastScreen
        val info = root.packageName?.toString() ?: packageName
        lastScreen = ScreenContext.collect(root, info, "")
        return lastScreen
    }

    suspend fun perform(action: DeviceAction): ActionResult {
        val valid = ActionValidator.validate(action).getOrElse {
            return ActionResult(false, actionName(action), "Invalid action: ${it.message}", error = it.message)
        }
        return try {
            when (valid) {
                is DeviceAction.OpenApp -> doOpenApp(valid)
                is DeviceAction.Click -> doClick(valid)
                is DeviceAction.TypeText -> doTypeText(valid)
                is DeviceAction.Scroll -> doScroll(valid)
                is DeviceAction.Swipe -> doSwipe(valid)
                is DeviceAction.PressBack -> doBack()
                is DeviceAction.ReadScreen -> {
                    val s = currentScreen()
                    ActionResult(true, "read_screen", s?.render() ?: "No screen data.", false)
                }
                is DeviceAction.Wait -> {
                    delay(valid.ms)
                    ActionResult(true, "wait", "Waited ${valid.ms}ms.", false)
                }
                is DeviceAction.Finish -> ActionResult(true, "finish", "Done.", false)
            }
        } catch (t: Throwable) {
            ActionResult(false, actionName(action), "Failed: ${t.message}", error = t.message)
        }
    }

    // --- executors (each verifies by comparing screen signatures) ---

    private suspend fun doOpenApp(a: DeviceAction.OpenApp): ActionResult {
        val pm = packageManager
        val launchables = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        val match = launchables.firstOrNull {
            it.loadLabel(pm).toString().equals(a.appName, ignoreCase = true)
        } ?: launchables.firstOrNull {
            it.loadLabel(pm).toString().contains(a.appName, ignoreCase = true)
        } ?: return ActionResult(false, "open_app", "No installed app matches “${a.appName}”.", error = "app_unavailable")
        val before = currentScreen()?.signature()
        val intent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return ActionResult(false, "open_app", "Couldn't launch ${a.appName}.", error = "launch_failed")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        delay(900)
        val after = currentScreen()?.signature()
        val changed = before != null && after != null && before != after
        return ActionResult(true, "open_app", "Opened ${match.loadLabel(pm)}.", changed)
    }

    private fun findNode(root: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (predicate(n)) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    private fun clickableAncestor(n: AccessibilityNodeInfo): AccessibilityNodeInfo {
        var cur: AccessibilityNodeInfo? = n
        while (cur != null && !cur.isClickable) cur = cur.parent
        return cur ?: n
    }

    private suspend fun doClick(a: DeviceAction.Click): ActionResult {
        val root = rootInActiveWindow
            ?: return ActionResult(false, "click", "No screen to tap on.", error = "no_screen")
        val before = currentScreen()?.signature()
        val node = findNode(root) {
            it.text?.toString()?.contains(a.target, ignoreCase = true) == true ||
                it.contentDescription?.toString()?.contains(a.target, ignoreCase = true) == true
        } ?: return ActionResult(false, "click", "Couldn't find “${a.target}” on screen.", error = "node_unavailable")
        if (!clickableAncestor(node).performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return ActionResult(false, "click", "Tap on “${a.target}” was rejected.", error = "action_rejected")
        }
        delay(750)
        val after = currentScreen()?.signature()
        return ActionResult(true, "click", "Tapped “${a.target}”.", before != after)
    }

    private suspend fun doTypeText(a: DeviceAction.TypeText): ActionResult {
        val root = rootInActiveWindow
            ?: return ActionResult(false, "type_text", "No screen to type into.", error = "no_screen")
        val target = findNode(root) { it.isFocused && it.isEditable }
            ?: findNode(root) {
                it.className?.toString()?.contains("EditText") == true
            } ?: return ActionResult(false, "type_text", "No text field is focused.", error = "node_unavailable")
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, a.text) }
        if (!target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return ActionResult(false, "type_text", "The field refused the text.", error = "action_rejected")
        }
        delay(600)
        val after = currentScreen()
        val present = after?.visibleText?.any { it.contains(a.text.take(24), ignoreCase = true) } == true
        return ActionResult(present, "type_text", if (present) "Typed into the field." else "Typed, but couldn't verify it on screen.", present, if (present) null else "verify_failed")
    }

    private suspend fun doScroll(a: DeviceAction.Scroll): ActionResult {
        val root = rootInActiveWindow
            ?: return ActionResult(false, "scroll", "No screen to scroll.", error = "no_screen")
        val before = currentScreen()?.signature()
        val node = findNode(root) { it.isScrollable }
            ?: return ActionResult(false, "scroll", "Nothing scrollable on this screen.", error = "node_unavailable")
        val act = if (a.down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (!node.performAction(act)) {
            return ActionResult(false, "scroll", "Scroll was rejected.", error = "action_rejected")
        }
        delay(700)
        val after = currentScreen()?.signature()
        return ActionResult(true, "scroll", if (a.down) "Scrolled down." else "Scrolled up.", before != after)
    }

    private suspend fun doSwipe(a: DeviceAction.Swipe): ActionResult {
        val metrics = resources.displayMetrics
        val path = Path().apply {
            moveTo(a.fromX * metrics.widthPixels, a.fromY * metrics.heightPixels)
            lineTo(a.toX * metrics.widthPixels, a.toY * metrics.heightPixels)
        }
        val before = currentScreen()?.signature()
        val done = dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 250)).build(),
            null, null
        )
        if (!done) return ActionResult(false, "swipe", "Swipe was rejected.", error = "action_rejected")
        delay(700)
        val after = currentScreen()?.signature()
        return ActionResult(true, "swipe", "Swiped.", before != after)
    }

    private suspend fun doBack(): ActionResult {
        val before = currentScreen()?.signature()
        if (!performGlobalAction(GLOBAL_ACTION_BACK)) {
            return ActionResult(false, "press_back", "Back was rejected.", error = "action_rejected")
        }
        delay(700)
        val after = currentScreen()?.signature()
        return ActionResult(true, "press_back", "Went back.", before != after)
    }

    companion object {
        @Volatile var instance: DeviceControlService? = null
            private set

        fun actionName(a: DeviceAction): String = when (a) {
            is DeviceAction.OpenApp -> "open_app"
            is DeviceAction.Click -> "click"
            is DeviceAction.TypeText -> "type_text"
            is DeviceAction.Scroll -> "scroll"
            is DeviceAction.Swipe -> "swipe"
            is DeviceAction.PressBack -> "press_back"
            is DeviceAction.ReadScreen -> "read_screen"
            is DeviceAction.Wait -> "wait"
            is DeviceAction.Finish -> "finish"
        }

        /** True when the user enabled Surge in system Accessibility settings. */
        fun isSystemEnabled(context: android.content.Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val me = ComponentName(context, DeviceControlService::class.java).flattenToString()
            return flat.split(':').any { it.equals(me, ignoreCase = true) }
        }
    }
}
