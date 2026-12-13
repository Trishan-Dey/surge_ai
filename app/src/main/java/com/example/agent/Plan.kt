package com.example.agent

/** One ordered step in a validated plan. */
data class PlanStep(
    val index: Int,
    val toolId: String,
    val arguments: Map<String, String> = emptyMap(),
    val description: String = ""
)

/** A proposed multi-step task. Nothing here executes until validated. */
data class Plan(
    val goal: String,
    val steps: List<PlanStep>,
    val summary: String = ""
)

sealed interface PlanValidation {
    data object Valid : PlanValidation
    data class Invalid(val reason: String) : PlanValidation
}

/**
 * Static plan gate. A plan is rejected before any tool runs when it has an
 * unknown tool, a malformed argument, a non-sequential index, or too many
 * steps. This is the contract that keeps a model from inventing capabilities.
 */
object PlanValidator {
    const val MAX_STEPS = 12
    const val MAX_GOAL_CHARS = 1000
    const val MAX_DESCRIPTION_CHARS = 500

    fun validate(
        plan: Plan,
        registry: ToolRegistry,
        maxSteps: Int = MAX_STEPS
    ): PlanValidation {
        if (plan.goal.isBlank()) return PlanValidation.Invalid("Plan goal is blank")
        if (plan.goal.length > MAX_GOAL_CHARS) {
            return PlanValidation.Invalid("Plan goal is too long")
        }
        if (plan.steps.isEmpty()) return PlanValidation.Invalid("Plan has no steps")
        if (plan.steps.size > maxSteps) {
            return PlanValidation.Invalid(
                "Plan has ${plan.steps.size} steps; maximum is $maxSteps"
            )
        }

        plan.steps.forEachIndexed { position, step ->
            if (step.index != position) {
                return PlanValidation.Invalid(
                    "Step indexes must be sequential from 0 (expected $position, got ${step.index})"
                )
            }
            val spec = registry.spec(step.toolId)
                ?: return PlanValidation.Invalid(
                    "Step $position uses unknown tool '${step.toolId}'"
                )
            if (step.description.length > MAX_DESCRIPTION_CHARS) {
                return PlanValidation.Invalid("Step $position description is too long")
            }
            when (val validation = registry.validate(ToolCall(step.toolId, step.arguments))) {
                is ToolValidation.Invalid -> return PlanValidation.Invalid(
                    "Step $position (${spec.id}): ${validation.reason}"
                )

                is ToolValidation.Valid -> Unit
            }
        }

        return PlanValidation.Valid
    }
}
