package com.example.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Explicit lifecycle for one agent task. */
enum class AgentState {
    IDLE,
    PLANNING,
    RUNNING,
    WAITING_FOR_CONFIRMATION,
    VERIFYING,
    COMPLETED,
    FAILED,
    CANCELLED
}

/** Audit record for one executed step. */
data class StepRecord(
    val step: PlanStep,
    val attempts: Int,
    val result: ToolResult?,
    val verification: Verification?,
    val startedAtMs: Long,
    val finishedAtMs: Long?
)

data class AgentSessionState(
    val state: AgentState = AgentState.IDLE,
    val goal: String = "",
    val plan: Plan? = null,
    val currentStepIndex: Int = -1,
    val records: List<StepRecord> = emptyList(),
    val message: String = "",
    val error: String? = null
)

/**
 * Observable state for one agent run. Updates are confined to [MutableStateFlow]
 * so the UI always sees a consistent snapshot and never a half-written flag.
 */
class AgentSession {
    private val _state = MutableStateFlow(AgentSessionState())
    val state: StateFlow<AgentSessionState> = _state.asStateFlow()

    fun reset() {
        _state.value = AgentSessionState()
    }

    fun planning(goal: String) {
        _state.update {
            it.copy(
                state = AgentState.PLANNING,
                goal = goal,
                plan = null,
                currentStepIndex = -1,
                records = emptyList(),
                message = "Planning",
                error = null
            )
        }
    }

    fun planReady(plan: Plan) {
        _state.update { it.copy(plan = plan, message = "Plan ready") }
    }

    fun running(index: Int, message: String = "Working") {
        _state.update {
            it.copy(
                state = AgentState.RUNNING,
                currentStepIndex = index,
                message = message
            )
        }
    }

    fun awaitingConfirmation(message: String) {
        _state.update {
            it.copy(state = AgentState.WAITING_FOR_CONFIRMATION, message = message)
        }
    }

    fun verifying(index: Int) {
        _state.update {
            it.copy(
                state = AgentState.VERIFYING,
                currentStepIndex = index,
                message = "Verifying"
            )
        }
    }

    fun record(record: StepRecord) {
        _state.update { it.copy(records = it.records + record) }
    }

    fun complete(message: String = "Done") {
        _state.update {
            it.copy(state = AgentState.COMPLETED, message = message, error = null)
        }
    }

    fun needsUser(message: String) {
        _state.update {
            it.copy(state = AgentState.WAITING_FOR_CONFIRMATION, message = message)
        }
    }

    fun fail(message: String) {
        _state.update {
            it.copy(state = AgentState.FAILED, message = message, error = message)
        }
    }

    fun cancel() {
        _state.update { it.copy(state = AgentState.CANCELLED, message = "Cancelled") }
    }
}
