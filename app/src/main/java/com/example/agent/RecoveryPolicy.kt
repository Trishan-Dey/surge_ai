package com.example.agent

sealed interface RecoveryAction {
    data class Retry(val attempt: Int, val delayMs: Long) : RecoveryAction
    data class AskUser(val reason: String) : RecoveryAction
    data class Abort(val reason: String) : RecoveryAction
}

/**
 * Bounded recovery. Transient, non-destructive failures may retry; destructive
 * actions never retry automatically and instead ask the user. Every path is
 * capped so a broken tool cannot loop forever.
 */
class RecoveryPolicy(
    private val maxAttemptsPerStep: Int = 2,
    private val retryDelayMs: Long = 250L
) {
    init {
        require(maxAttemptsPerStep in 1..5) { "maxAttemptsPerStep must be 1..5" }
        require(retryDelayMs in 0..10_000) { "retryDelayMs must be 0..10000" }
    }

    fun decide(
        step: PlanStep,
        spec: ToolSpec,
        attempt: Int,
        result: ToolResult
    ): RecoveryAction {
        val reason = result.error ?: "Step did not verify"
        val mayRetry = result.retryable &&
            attempt < maxAttemptsPerStep &&
            spec.risk < RiskLevel.HIGH

        if (mayRetry) {
            return RecoveryAction.Retry(attempt = attempt + 1, delayMs = retryDelayMs)
        }
        return if (spec.risk >= RiskLevel.HIGH) {
            RecoveryAction.AskUser(
                "$reason. This is a ${spec.risk.name.lowercase()} action, so I stopped."
            )
        } else {
            RecoveryAction.Abort(reason)
        }
    }
}
