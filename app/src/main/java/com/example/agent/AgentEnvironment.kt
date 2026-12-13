package com.example.agent

import com.example.control.AndroidAction
import com.example.control.ActionResult
import com.example.control.ScreenContext
import com.example.control.SurgeAccessibilityService
import com.example.control.SurgeControlEngine

/**
 * Everything the orchestrator needs from the device, behind an interface so
 * the loop can be unit-tested without an AccessibilityService.
 */
interface AgentEnvironment {
    fun isAvailable(): Boolean
    fun observe(): ScreenContext
    suspend fun act(action: AndroidAction): ActionResult
}

/** Production binding: the real accessibility service + control engine. */
class AccessibilityAgentEnvironment(
    private val engine: SurgeControlEngine = SurgeControlEngine()
) : AgentEnvironment {

    override fun isAvailable(): Boolean = engine.isEnabled()

    override fun observe(): ScreenContext =
        SurgeAccessibilityService.instance?.readScreen() ?: ScreenContext()

    override suspend fun act(action: AndroidAction): ActionResult =
        engine.execute(listOf(action)).firstOrNull()
            ?: ActionResult(false, action, "Action was not executed")
}

/** One turn of the observe → plan loop, handed to the planner. */
data class AgentPlanRequest(
    val goal: String,
    val stepIndex: Int,
    val maxSteps: Int,
    val screen: ScreenContext,
    val history: List<String>,
    /** Long-term memories retrieved for this goal; background, not the request. */
    val memories: List<String> = emptyList()
)

/** Chooses the next single step. Implementations may be LLM-backed or local. */
fun interface AgentStepPlanner {
    suspend fun next(request: AgentPlanRequest): String
}

/** Short affirmative / negative replies used by the confirmation gate. */
object AgentPhrases {

    enum class Reply { AFFIRM, DECLINE, OTHER }

    private val affirmations = listOf(
        "yes", "yeah", "yep", "yup", "sure", "confirm", "confirmed", "ok", "okay",
        "go ahead", "do it", "proceed", "affirmative", "engage", "activate",
        "go for it", "sounds good", "please do"
    )

    private val declines = listOf(
        "no", "nope", "cancel", "never mind", "nevermind", "not now", "later",
        "dismiss", "leave it", "stop", "abort", "don't", "do not"
    )

    fun classifyReply(text: String): Reply {
        val t = text.trim().lowercase()
            .replace(Regex("[,!?.]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (t.isEmpty()) return Reply.OTHER
        if (affirmations.any { t == it || t.startsWith("$it ") }) return Reply.AFFIRM
        if (declines.any { t == it || t.startsWith("$it ") }) return Reply.DECLINE
        return Reply.OTHER
    }
}
