package com.example.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** Everything the user needs to make an informed confirmation decision. */
data class ConfirmationRequest(
    val step: PlanStep,
    val spec: ToolSpec,
    val decision: RiskDecision
)

sealed interface ExecutionOutcome {
    data class Completed(val records: List<StepRecord>) : ExecutionOutcome
    data class Failed(val records: List<StepRecord>, val reason: String) : ExecutionOutcome
    data class NeedsUser(
        val records: List<StepRecord>,
        val reason: String,
        val pending: ConfirmationRequest? = null
    ) : ExecutionOutcome

    data object Cancelled : ExecutionOutcome
}

/**
 * Observe -> act -> verify executor.
 *
 * Each step is validated, risk-checked, executed with a hard timeout, then
 * verified before the next step starts. Recovery is bounded; cancellation is
 * cooperative through the calling coroutine and always rethrown.
 */
class AgentExecutor(
    private val registry: ToolRegistry,
    private val verifier: Verifier = DefaultVerifier(),
    private val recovery: RecoveryPolicy = RecoveryPolicy(),
    private val stepTimeoutMs: Long = 15_000L,
    private val maxSteps: Int = PlanValidator.MAX_STEPS,
    private val now: () -> Long = System::currentTimeMillis
) {
    suspend fun execute(
        plan: Plan,
        context: ToolContext = ToolContext(),
        confirm: suspend (ConfirmationRequest) -> Boolean = { false },
        onStepStart: (PlanStep, Int) -> Unit = { _, _ -> },
        onStep: (StepRecord) -> Unit = {}
    ): ExecutionOutcome {
        when (val validation = PlanValidator.validate(plan, registry, maxSteps)) {
            is PlanValidation.Invalid ->
                return ExecutionOutcome.Failed(emptyList(), validation.reason)

            PlanValidation.Valid -> Unit
        }

        val records = mutableListOf<StepRecord>()

        for (step in plan.steps) {
            currentCoroutineContext().ensureActive()
            onStepStart(step, step.index)

            val spec = registry.spec(step.toolId)
                ?: return ExecutionOutcome.Failed(records, "Unknown tool '${step.toolId}'")
            val validation = registry.validate(ToolCall(step.toolId, step.arguments))
            if (validation is ToolValidation.Invalid) {
                return ExecutionOutcome.Failed(
                    records,
                    "Step ${step.index}: ${validation.reason}"
                )
            }
            val call = (validation as ToolValidation.Valid).call

            val decision = RiskPolicy.evaluate(spec)
            if (decision.requiresConfirmation) {
                val request = ConfirmationRequest(step, spec, decision)
                if (!confirm(request)) {
                    return ExecutionOutcome.NeedsUser(
                        records = records,
                        reason = "Confirmation was not granted for " +
                            "'${step.description.ifBlank { spec.description }}'.",
                        pending = request
                    )
                }
            }

            val startedAt = now()
            var attempt = 1
            var lastResult: ToolResult? = null
            var lastVerification: Verification? = null

            while (true) {
                currentCoroutineContext().ensureActive()

                val result = withTimeoutOrNull(stepTimeoutMs) {
                    registry.execute(call, context)
                } ?: ToolResult.fail(
                    "Step timed out after ${stepTimeoutMs}ms",
                    retryable = true
                )

                val verification = withTimeoutOrNull(stepTimeoutMs) {
                    verifier.verify(step, spec, result)
                } ?: Verification.failed("Verification timed out after ${stepTimeoutMs}ms")

                lastResult = result
                lastVerification = verification

                if (result.success && verification.passed) {
                    val record = StepRecord(step, attempt, result, verification, startedAt, now())
                    records += record
                    onStep(record)
                    break
                }

                val failedResult = if (result.success) {
                    ToolResult.fail(verification.reason, retryable = result.retryable)
                } else {
                    result
                }

                when (val action = recovery.decide(step, spec, attempt, failedResult)) {
                    is RecoveryAction.Retry -> {
                        attempt = action.attempt
                        if (action.delayMs > 0) delay(action.delayMs)
                    }

                    is RecoveryAction.AskUser -> {
                        val record = StepRecord(
                            step, attempt, lastResult, lastVerification, startedAt, now()
                        )
                        records += record
                        onStep(record)
                        return ExecutionOutcome.NeedsUser(records, action.reason)
                    }

                    is RecoveryAction.Abort -> {
                        val record = StepRecord(
                            step, attempt, lastResult, lastVerification, startedAt, now()
                        )
                        records += record
                        onStep(record)
                        return ExecutionOutcome.Failed(records, action.reason)
                    }
                }
            }
        }

        currentCoroutineContext().ensureActive()
        return ExecutionOutcome.Completed(records)
    }
}
