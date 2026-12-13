package com.example.agent

/**
 * Risk carried by a tool. The agent may only choose tools that were registered
 * at build time; the model can never emit code or an unknown capability.
 */
enum class RiskLevel { LOW, MEDIUM, HIGH, CRITICAL }

/** One declared input of a tool. Arguments are validated before execution. */
data class ToolParameter(
    val name: String,
    val description: String,
    val required: Boolean = false,
    val maxLength: Int = 500,
    val allowedValues: Set<String>? = null
)

/**
 * Immutable description of a validated capability.
 *
 * [requiresConfirmation] defaults to true for HIGH and CRITICAL actions, so a
 * tool cannot accidentally opt out of the confirmation gate by forgetting to
 * set a flag.
 */
data class ToolSpec(
    val id: String,
    val description: String,
    val risk: RiskLevel = RiskLevel.LOW,
    val requiresConfirmation: Boolean = risk >= RiskLevel.HIGH,
    val parameters: List<ToolParameter> = emptyList()
) {
    init {
        require(id.isNotBlank()) { "Tool id is blank" }
        require(description.isNotBlank()) { "Tool description is blank" }
    }
}

/** A model-proposed tool call. Arguments are plain strings, never code. */
data class ToolCall(
    val toolId: String,
    val arguments: Map<String, String> = emptyMap()
)

/**
 * Outcome of a tool. A failed result must explain itself; a successful result
 * must not carry an error. Tools never throw for ordinary failures.
 */
data class ToolResult(
    val success: Boolean,
    val output: String = "",
    val error: String? = null,
    val retryable: Boolean = false,
    val data: Map<String, String> = emptyMap()
) {
    init {
        if (success) {
            require(error == null) { "A successful result cannot carry an error" }
        } else {
            require(!error.isNullOrBlank()) { "A failed result must explain why" }
        }
    }

    companion object {
        fun ok(output: String = "", data: Map<String, String> = emptyMap()): ToolResult =
            ToolResult(success = true, output = output, data = data)

        fun fail(error: String, retryable: Boolean = false): ToolResult =
            ToolResult(success = false, error = error, retryable = retryable)
    }
}

/** Per-run context supplied by the executor. */
class ToolContext(
    val conversationId: Int? = null,
    val cancellation: () -> Boolean = { false }
)

/** A capability the agent is allowed to use. */
interface AgentTool {
    val spec: ToolSpec

    suspend fun execute(call: ToolCall, context: ToolContext): ToolResult
}
