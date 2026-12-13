package com.example.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Single-task orchestrator: plan -> confirm -> execute -> verify -> report.
 *
 * Only one run may be active. Starting a new task cancels the previous one;
 * [cancel] is safe to call from a voice "stop" command and always leaves the
 * session in an explicit terminal state.
 */
class AgentOrchestrator(
    private val planner: Planner,
    private val executor: AgentExecutor,
    private val scope: CoroutineScope
) {
    private val session = AgentSession()
    val state = session.state
    private var job: Job? = null

    fun start(
        goal: String,
        confirm: suspend (ConfirmationRequest) -> Boolean = { false },
        onFinished: (ExecutionOutcome) -> Unit = {}
    ): Job {
        job?.cancel()
        session.reset()
        session.planning(goal)

        val newJob = scope.launch {
            try {
                when (val planned = planner.plan(goal)) {
                    is PlannerResult.NeedsClarification -> {
                        session.fail(planned.question)
                        onFinished(ExecutionOutcome.Failed(emptyList(), planned.question))
                    }

                    is PlannerResult.Unsupported -> {
                        session.fail(planned.reason)
                        onFinished(ExecutionOutcome.Failed(emptyList(), planned.reason))
                    }

                    is PlannerResult.Ready -> {
                        session.planReady(planned.plan)
                        val outcome = executor.execute(
                            plan = planned.plan,
                            confirm = { request ->
                                session.awaitingConfirmation(request.decision.reason)
                                confirm(request)
                            },
                            onStepStart = { step, index ->
                                session.running(
                                    index,
                                    step.description.ifBlank { "Working" }
                                )
                            },
                            onStep = { record -> session.record(record) }
                        )

                        currentCoroutineContext().ensureActive()
                        when (outcome) {
                            is ExecutionOutcome.Completed -> session.complete(
                                "Done in ${outcome.records.size} step(s)."
                            )

                            is ExecutionOutcome.Failed -> session.fail(outcome.reason)
                            is ExecutionOutcome.NeedsUser -> session.needsUser(outcome.reason)
                            ExecutionOutcome.Cancelled -> session.cancel()
                        }
                        onFinished(outcome)
                    }
                }
            } catch (c: CancellationException) {
                session.cancel()
                throw c
            } catch (t: Throwable) {
                val message = t.message ?: "The task failed."
                session.fail(message)
                onFinished(ExecutionOutcome.Failed(emptyList(), message))
            }
        }
        job = newJob
        return newJob
    }

    fun cancel() {
        job?.cancel()
        session.cancel()
    }
}
