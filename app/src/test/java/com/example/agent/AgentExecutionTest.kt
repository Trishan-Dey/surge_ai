package com.example.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentExecutorTest {

    private fun fakeTool(
        id: String,
        risk: RiskLevel = RiskLevel.LOW,
        requiresConfirmation: Boolean = risk >= RiskLevel.HIGH,
        block: suspend (ToolCall) -> ToolResult
    ): AgentTool = object : AgentTool {
        override val spec = ToolSpec(id, "Test tool", risk, requiresConfirmation)
        override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult =
            block(call)
    }

    private fun singleStepPlan(toolId: String): Plan =
        Plan(goal = "test", steps = listOf(PlanStep(0, toolId)), summary = "test")

    @Test
    fun successfulStepIsRecorded() = runTest {
        val tool = fakeTool("tool_echo") { ToolResult.ok("done") }
        val executor = AgentExecutor(ToolRegistry.of(tool))
        val outcome = executor.execute(singleStepPlan("tool_echo"))
        assertTrue(outcome is ExecutionOutcome.Completed)
        val records = (outcome as ExecutionOutcome.Completed).records
        assertEquals(1, records.size)
        assertTrue(records.single().result!!.success)
        assertTrue(records.single().verification!!.passed)
    }

    @Test
    fun verificationFailureStopsLowRiskPlan() = runTest {
        val tool = fakeTool("tool_echo") { ToolResult.ok("claimed success") }
        val executor = AgentExecutor(
            registry = ToolRegistry.of(tool),
            verifier = Verifier { _, _, _ -> Verification.failed("post-condition failed") }
        )
        val outcome = executor.execute(singleStepPlan("tool_echo"))
        assertTrue(outcome is ExecutionOutcome.Failed)
        assertTrue((outcome as ExecutionOutcome.Failed).reason.contains("post-condition"))
    }

    @Test
    fun retryableFailureRetriesThenSucceeds() = runTest {
        var calls = 0
        val tool = fakeTool("retry_tool") {
            calls++
            if (calls == 1) ToolResult.fail("temporary", retryable = true)
            else ToolResult.ok("done")
        }
        val executor = AgentExecutor(
            registry = ToolRegistry.of(tool),
            recovery = RecoveryPolicy(maxAttemptsPerStep = 2, retryDelayMs = 0)
        )
        val outcome = executor.execute(singleStepPlan("retry_tool"))
        assertTrue(outcome is ExecutionOutcome.Completed)
        assertEquals(2, calls)
        assertEquals(2, (outcome as ExecutionOutcome.Completed).records.single().attempts)
    }

    @Test
    fun highRiskStepWithoutConfirmationDoesNotExecute() = runTest {
        var calls = 0
        val tool = fakeTool("high_tool", RiskLevel.HIGH) {
            calls++
            ToolResult.ok("done")
        }
        val executor = AgentExecutor(ToolRegistry.of(tool))
        val outcome = executor.execute(singleStepPlan("high_tool"), confirm = { false })
        assertTrue(outcome is ExecutionOutcome.NeedsUser)
        assertEquals(0, calls)
    }

    @Test
    fun highRiskStepRunsAfterConfirmation() = runTest {
        var calls = 0
        val tool = fakeTool("high_tool", RiskLevel.HIGH) {
            calls++
            ToolResult.ok("done")
        }
        val executor = AgentExecutor(ToolRegistry.of(tool))
        val outcome = executor.execute(singleStepPlan("high_tool"), confirm = { true })
        assertTrue(outcome is ExecutionOutcome.Completed)
        assertEquals(1, calls)
    }

    @Test
    fun cancellationPropagatesAndStopsExecution() = runTest {
        val gate = CompletableDeferred<Unit>()
        val tool = fakeTool("slow_tool") {
            gate.await()
            ToolResult.ok("done")
        }
        val executor = AgentExecutor(ToolRegistry.of(tool))
        var cancelled = false
        val job = launch {
            try {
                executor.execute(singleStepPlan("slow_tool"))
            } catch (c: CancellationException) {
                cancelled = true
            }
        }
        runCurrent()
        job.cancel()
        job.join()
        assertTrue(cancelled)
    }

    @Test
    fun stepTimeoutBecomesFailure() = runTest {
        val tool = fakeTool("slow_tool") {
            delay(10_000)
            ToolResult.ok("done")
        }
        val executor = AgentExecutor(
            registry = ToolRegistry.of(tool),
            recovery = RecoveryPolicy(maxAttemptsPerStep = 1),
            stepTimeoutMs = 50
        )
        val outcome = executor.execute(singleStepPlan("slow_tool"))
        assertTrue(outcome is ExecutionOutcome.Failed)
        assertTrue((outcome as ExecutionOutcome.Failed).reason.contains("timed out"))
    }
}

class AgentOrchestratorTest {

    private fun echoRegistry(): ToolRegistry = ToolRegistry.of(
        object : AgentTool {
            override val spec = ToolSpec("tool_echo", "Echo")
            override suspend fun execute(call: ToolCall, context: ToolContext) =
                ToolResult.ok("done")
        }
    )

    @Test
    fun readyPlanCompletes() = runTest {
        val planner = Planner {
            PlannerResult.Ready(Plan("goal", listOf(PlanStep(0, "tool_echo"))))
        }
        val orchestrator = AgentOrchestrator(planner, AgentExecutor(echoRegistry()), this)
        orchestrator.start("goal").join()
        assertEquals(AgentState.COMPLETED, orchestrator.state.value.state)
        assertEquals(1, orchestrator.state.value.records.size)
    }

    @Test
    fun unsupportedGoalFails() = runTest {
        val planner = Planner { PlannerResult.Unsupported("no tool") }
        val orchestrator = AgentOrchestrator(planner, AgentExecutor(echoRegistry()), this)
        orchestrator.start("goal").join()
        assertEquals(AgentState.FAILED, orchestrator.state.value.state)
    }

    @Test
    fun cancellationLeavesCancelledState() = runTest {
        val gate = CompletableDeferred<Unit>()
        val tool = object : AgentTool {
            override val spec = ToolSpec("slow_tool", "Slow")
            override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
                gate.await()
                return ToolResult.ok("done")
            }
        }
        val planner = Planner {
            PlannerResult.Ready(Plan("goal", listOf(PlanStep(0, "slow_tool"))))
        }
        val orchestrator = AgentOrchestrator(
            planner,
            AgentExecutor(ToolRegistry.of(tool)),
            this
        )
        val job = orchestrator.start("goal")
        runCurrent()
        orchestrator.cancel()
        job.join()
        assertEquals(AgentState.CANCELLED, orchestrator.state.value.state)
    }
}
