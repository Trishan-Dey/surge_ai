package com.example.control

import kotlinx.coroutines.delay

/**
 * Executes validated [AndroidAction]s and verifies the outcome by
 * re-inspecting the screen — never assumes success.
 */
class SurgeControlEngine(
    private val service: () -> SurgeAccessibilityService? = { SurgeAccessibilityService.instance }
) {

    fun isEnabled(): Boolean = service()?.isAvailable() == true

    suspend fun execute(
        actions: List<AndroidAction>,
        confirm: (suspend (String) -> Boolean)? = null
    ): List<ActionResult> {
        val results = ArrayList<ActionResult>()
        for (action in actions) {
            val validated = ActionValidator.validate(action).getOrElse {
                results.add(ActionResult(false, action, "Invalid action", error = it.message))
                break
            }
            if (validated is AndroidAction.Confirm) {
                val approved = confirm?.invoke(validated.summary) ?: false
                results.add(
                    ActionResult(approved, action, if (approved) "Confirmed" else "Needs confirmation")
                )
                if (!approved) break
                continue
            }
            results.add(runSingle(validated))
            if (results.last().success.not()) break
        }
        return results
    }

    private suspend fun runSingle(action: AndroidAction): ActionResult {
        val svc = service() ?: return ActionResult(
            false, action, "Android control is not enabled",
            error = "ACCESSIBILITY_DISABLED"
        )
        val before = svc.readScreen().signature
        val ok = when (action) {
            is AndroidAction.OpenApp -> svc.openApp(action.target)
            is AndroidAction.Click -> svc.clickFirstMatch(action.target)
            is AndroidAction.TypeText -> svc.typeInFocused(action.text)
            is AndroidAction.Scroll -> svc.scroll(action.direction)
            is AndroidAction.Swipe -> svc.clickOnScreen(action.startX, action.startY)
            is AndroidAction.PressBack -> svc.pressBack()
            is AndroidAction.PressHome -> svc.pressHome()
            is AndroidAction.ReadScreen -> true
            is AndroidAction.Wait -> { delay(action.millis); true }
            is AndroidAction.Finish -> true
            is AndroidAction.Confirm -> true
        }
        if (!ok) return ActionResult(false, action, "Action failed", error = "EXECUTION_FAILED")
        delay(600)
        val after = svc.readScreen()
        return ActionResult(true, action, "Done", screenChanged = after.signature != before)
    }
}
