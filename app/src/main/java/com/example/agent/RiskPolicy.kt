package com.example.agent

/** The confirmation requirement for one tool or a whole plan. */
data class RiskDecision(
    val risk: RiskLevel,
    val requiresConfirmation: Boolean,
    val reason: String
)

/**
 * Central risk gate.
 *
 * HIGH and CRITICAL actions always require explicit confirmation, regardless
 * of what the planner or model requested. A plan inherits the highest risk of
 * any of its steps.
 */
object RiskPolicy {

    fun evaluate(spec: ToolSpec): RiskDecision = when {
        spec.risk >= RiskLevel.CRITICAL -> RiskDecision(
            risk = spec.risk,
            requiresConfirmation = true,
            reason = "Critical action: explicit confirmation is always required."
        )

        spec.risk >= RiskLevel.HIGH -> RiskDecision(
            risk = spec.risk,
            requiresConfirmation = true,
            reason = "High-risk action: explicit confirmation is always required."
        )

        spec.risk >= RiskLevel.MEDIUM -> RiskDecision(
            risk = spec.risk,
            requiresConfirmation = spec.requiresConfirmation,
            reason = if (spec.requiresConfirmation) {
                "This action changes data and needs confirmation."
            } else {
                "Medium-risk action."
            }
        )

        spec.requiresConfirmation -> RiskDecision(
            risk = spec.risk,
            requiresConfirmation = true,
            reason = "This tool is configured to require confirmation."
        )

        else -> RiskDecision(
            risk = spec.risk,
            requiresConfirmation = false,
            reason = "Low-risk action."
        )
    }

    fun evaluatePlan(plan: Plan, registry: ToolRegistry): RiskDecision {
        var highest = RiskLevel.LOW
        var requiresConfirmation = false
        var reason = "Low-risk plan."

        for (step in plan.steps) {
            val spec = registry.spec(step.toolId) ?: continue
            val decision = evaluate(spec)
            if (decision.risk > highest) highest = decision.risk
            if (decision.requiresConfirmation) {
                requiresConfirmation = true
                reason = "Step '${step.description.ifBlank { spec.description }}': ${decision.reason}"
            }
        }

        return RiskDecision(highest, requiresConfirmation, reason)
    }
}
