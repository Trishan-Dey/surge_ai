package com.example.agent

sealed interface PlannerResult {
    data class Ready(val plan: Plan) : PlannerResult
    data class NeedsClarification(val question: String) : PlannerResult
    data class Unsupported(val reason: String) : PlannerResult
}

/** Turns a goal into a plan. Implementations are suspend so an LLM-backed one
 *  can be added later without changing the executor. */
fun interface Planner {
    suspend fun plan(goal: String): PlannerResult
}

/** One deterministic mapping from a recognised goal shape to a fixed plan. */
fun interface PlanningRule {
    fun plan(goal: String): Plan?
}

/**
 * Deterministic planner for well-known, safe tasks.
 *
 * Rules only emit tool ids that exist in the registry; the executor validates
 * every step again. Anything not covered is reported as unsupported rather
 * than guessed.
 */
class DeterministicPlanner(private val rules: List<PlanningRule>) : Planner {
    override suspend fun plan(goal: String): PlannerResult {
        val trimmed = goal.trim()
        if (trimmed.isEmpty()) {
            return PlannerResult.NeedsClarification("What would you like me to do?")
        }
        for (rule in rules) {
            rule.plan(trimmed)?.let { return PlannerResult.Ready(it) }
        }
        return PlannerResult.Unsupported("I don't have a safe tool for that yet.")
    }
}
