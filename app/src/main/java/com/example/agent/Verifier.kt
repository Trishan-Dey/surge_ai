package com.example.agent

/** Outcome of checking that a step actually achieved what it claimed. */
data class Verification(val passed: Boolean, val reason: String) {
    companion object {
        fun passed(reason: String = "Verified"): Verification = Verification(true, reason)
        fun failed(reason: String): Verification = Verification(false, reason)
    }
}

/**
 * Post-condition check run after every tool call.
 *
 * The default trusts the tool's own success flag; tools with stronger
 * guarantees (screen changed, row written, note present) can register a
 * dedicated verifier in [ToolVerifierRegistry].
 */
fun interface Verifier {
    suspend fun verify(step: PlanStep, spec: ToolSpec, result: ToolResult): Verification
}

class DefaultVerifier : Verifier {
    override suspend fun verify(
        step: PlanStep,
        spec: ToolSpec,
        result: ToolResult
    ): Verification = if (result.success) {
        Verification.passed("Tool reported success")
    } else {
        Verification.failed(result.error ?: "Tool failed")
    }
}

class ToolVerifierRegistry(
    private val byTool: Map<String, Verifier> = emptyMap(),
    private val fallback: Verifier = DefaultVerifier()
) : Verifier {
    override suspend fun verify(
        step: PlanStep,
        spec: ToolSpec,
        result: ToolResult
    ): Verification = (byTool[step.toolId] ?: fallback).verify(step, spec, result)
}
