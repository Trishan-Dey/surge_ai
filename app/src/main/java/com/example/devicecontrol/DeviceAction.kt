package com.example.devicecontrol

/**
 * Controlled device actions. The AI (or intent classifier) may ONLY emit
 * these — never arbitrary code. Every action is validated by
 * [ActionValidator] before execution and verified afterwards by the engine.
 */
sealed interface DeviceAction {
    /** Open an installed app by its display name (e.g. "Settings"). */
    data class OpenApp(val appName: String) : DeviceAction
    /** Tap the first clickable node whose text matches [target]. */
    data class Click(val target: String) : DeviceAction
    /** Type [text] into the focused or first editable field. Confirm-gated. */
    data class TypeText(val text: String) : DeviceAction
    /** Scroll the first scrollable container. */
    data class Scroll(val down: Boolean = true) : DeviceAction
    /** Swipe from relative coords (0..1) to relative coords. */
    data class Swipe(
        val fromX: Float, val fromY: Float, val toX: Float, val toY: Float
    ) : DeviceAction
    /** System back. */
    data object PressBack : DeviceAction
    /** Read the current screen into a compressed [ScreenContext]. */
    data object ReadScreen : DeviceAction
    /** Wait [ms] for UI to settle (capped by validator). */
    data class Wait(val ms: Long = 750L) : DeviceAction
    /** End of plan marker. */
    data object Finish : DeviceAction
}

/** Outcome of one executed action, after verification. */
data class ActionResult(
    val success: Boolean,
    val action: String,
    val message: String,
    val screenChanged: Boolean = false,
    val error: String? = null
)

/** A validated, executable plan: ordered actions plus a human summary. */
data class DevicePlan(
    val actions: List<DeviceAction>,
    val summary: String,
    val needsConfirmation: Boolean
)

/**
 * Static validation gate: every action is checked BEFORE execution.
 * Consequential actions (anything that writes/sends/posts) always require
 * explicit user confirmation, regardless of what the AI asked for.
 */
object ActionValidator {
    const val MAX_WAIT_MS = 3000L
    const val MAX_TEXT_LEN = 500

    fun validate(action: DeviceAction): Result<DeviceAction> = when (action) {
        is DeviceAction.OpenApp ->
            if (action.appName.isBlank()) Result.failure(IllegalArgumentException("Empty app name"))
            else Result.success(action.copy(appName = action.appName.trim().take(60)))
        is DeviceAction.Click ->
            if (action.target.isBlank()) Result.failure(IllegalArgumentException("Empty click target"))
            else Result.success(action.copy(target = action.target.trim().take(120)))
        is DeviceAction.TypeText ->
            if (action.text.isBlank()) Result.failure(IllegalArgumentException("Empty text"))
            else Result.success(action.copy(text = action.text.take(MAX_TEXT_LEN)))
        is DeviceAction.Scroll -> Result.success(action)
        is DeviceAction.Swipe -> {
            val ok = listOf(action.fromX, action.fromY, action.toX, action.toY).all { it in 0f..1f }
            if (!ok) Result.failure(IllegalArgumentException("Swipe coordinates must be 0..1"))
            else Result.success(action)
        }
        is DeviceAction.PressBack -> Result.success(action)
        is DeviceAction.ReadScreen -> Result.success(action)
        is DeviceAction.Wait ->
            Result.success(action.copy(ms = action.ms.coerceIn(100L, MAX_WAIT_MS)))
        is DeviceAction.Finish -> Result.success(action)
    }

    /** True for actions with outward effects: must pass the confirm gate. */
    fun requiresConfirmation(action: DeviceAction): Boolean =
        action is DeviceAction.TypeText
}

/** What kind of device request (if any) a chat message carries. */
sealed interface DeviceIntent {
    data class Control(val plan: DevicePlan) : DeviceIntent
    data object ReadScreen : DeviceIntent
}

/**
 * Whole-message intent classifier. Conservative by design: only exact,
 * unambiguous command shapes route to device control — everything else is
 * normal chat. No second AI system involved.
 */
object DeviceIntentClassifier {
    private val openRe = Regex("^open\\s+([a-zA-Z][\\w .&'\\-]{0,40})$", RegexOption.IGNORE_CASE)
    private val backRe = Regex("^(go\\s+back|press\\s+back|back)$", RegexOption.IGNORE_CASE)
    private val scrollDownRe = Regex("^(scroll\\s+down|swipe\\s+down)$", RegexOption.IGNORE_CASE)
    private val scrollUpRe = Regex("^(scroll\\s+up|swipe\\s+up)$", RegexOption.IGNORE_CASE)
    private val clickRe = Regex("^(tap|click)(\\s+on)?\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val typeRe = Regex("^type\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val readRe = Regex(
        "^(read(\\s+my)?\\s+screen|what('| i)s on my screen|describe (my|this) screen)$",
        RegexOption.IGNORE_CASE
    )
    private val yesRe = Regex("^(yes|yeah|yep|ok|okay|sure|do it|confirm|proceed|send it)$", RegexOption.IGNORE_CASE)

    fun isConfirmation(text: String): Boolean = yesRe.matches(text.trim())

    fun classify(text: String): DeviceIntent? {
        val t = text.trim()
        if (t.isEmpty()) return null
        if (readRe.matches(t)) return DeviceIntent.ReadScreen
        backRe.matches(t)?.let { return DeviceIntent.Control(plan(
            listOf(DeviceAction.PressBack, DeviceAction.Finish), "Go back", false)) }
        if (scrollDownRe.matches(t)) return DeviceIntent.Control(plan(
            listOf(DeviceAction.Scroll(down = true), DeviceAction.Finish), "Scroll down", false))
        if (scrollUpRe.matches(t)) return DeviceIntent.Control(plan(
            listOf(DeviceAction.Scroll(down = false), DeviceAction.Finish), "Scroll up", false))
        openRe.find(t)?.let { m ->
            val app = m.groupValues[1].trim()
            if (app.isNotEmpty()) return DeviceIntent.Control(plan(
                listOf(DeviceAction.OpenApp(app), DeviceAction.Wait(), DeviceAction.Finish),
                "Open $app", false))
        }
        clickRe.find(t)?.let { m ->
            val target = m.groupValues[3].trim()
            if (target.isNotEmpty()) return DeviceIntent.Control(plan(
                listOf(DeviceAction.Click(target), DeviceAction.Wait(), DeviceAction.Finish),
                "Tap “$target”", false))
        }
        typeRe.find(t)?.let { m ->
            val body = m.groupValues[1].trim()
            if (body.isNotEmpty()) return DeviceIntent.Control(plan(
                listOf(DeviceAction.TypeText(body), DeviceAction.Finish),
                "Type “${body.take(60)}”", true))
        }
        return null
    }

    private fun plan(actions: List<DeviceAction>, summary: String, confirm: Boolean): DevicePlan {
        val needsConfirm = confirm || actions.any { ActionValidator.requiresConfirmation(it) }
        return DevicePlan(actions, summary, needsConfirm)
    }
}
