package com.example.agent

/**
 * A production-facing view over the typed action tools.
 *
 * The chat pipeline asks this layer only after it has confirmed the text has
 * an unambiguous action shape. Everything else stays normal conversation.
 */
class ActionLayer(
    val registry: ToolRegistry,
    private val planner: Planner,
    private val executor: AgentExecutor
) {

    /** Plans a goal, or returns null when the goal is not a known action. */
    suspend fun plan(goal: String): Plan? =
        (planner.plan(goal) as? PlannerResult.Ready)?.plan

    fun risk(plan: Plan): RiskDecision = RiskPolicy.evaluatePlan(plan, registry)

    suspend fun execute(
        plan: Plan,
        confirm: suspend (ConfirmationRequest) -> Boolean
    ): ExecutionOutcome = executor.execute(plan, confirm = confirm)

    /** Plain-language result that quotes what the tools actually reported. */
    fun render(outcome: ExecutionOutcome): String = when (outcome) {
        is ExecutionOutcome.Completed -> {
            val outputs = outcome.records.mapNotNull { record ->
                record.result?.output?.trim()?.takeIf { it.isNotEmpty() }
            }.distinct()
            outputs.joinToString("\n").ifBlank { "Done." }
        }

        is ExecutionOutcome.Failed ->
            "I couldn't do that: ${outcome.reason}"

        is ExecutionOutcome.NeedsUser -> outcome.pending?.let { pending ->
            "I need your confirmation before I ${pending.step.description.ifBlank { pending.spec.description }.replaceFirstChar { it.lowercase() }}. Say yes to continue, or no to cancel."
        } ?: outcome.reason

        ExecutionOutcome.Cancelled -> "Cancelled."
    }
}
