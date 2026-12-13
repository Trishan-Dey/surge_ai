package com.example.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RiskPolicyTest {

    @Test
    fun lowRiskNeedsNoConfirmation() {
        val decision = RiskPolicy.evaluate(ToolSpec("read_tool", "Read only"))
        assertFalse(decision.requiresConfirmation)
        assertEquals(RiskLevel.LOW, decision.risk)
    }

    @Test
    fun mediumRiskUsesExplicitFlag() {
        val noConfirm = RiskPolicy.evaluate(
            ToolSpec("medium_tool", "Medium", risk = RiskLevel.MEDIUM)
        )
        assertFalse(noConfirm.requiresConfirmation)

        val confirm = RiskPolicy.evaluate(
            ToolSpec(
                "medium_write",
                "Medium write",
                risk = RiskLevel.MEDIUM,
                requiresConfirmation = true
            )
        )
        assertTrue(confirm.requiresConfirmation)
    }

    @Test
    fun highRiskAlwaysConfirmsEvenIfFlagSaysNo() {
        val decision = RiskPolicy.evaluate(
            ToolSpec(
                "high_tool",
                "High",
                risk = RiskLevel.HIGH,
                requiresConfirmation = false
            )
        )
        assertTrue(decision.requiresConfirmation)
        assertEquals(RiskLevel.HIGH, decision.risk)
    }

    @Test
    fun criticalRiskAlwaysConfirmsEvenIfFlagSaysNo() {
        val decision = RiskPolicy.evaluate(
            ToolSpec(
                "critical_tool",
                "Critical",
                risk = RiskLevel.CRITICAL,
                requiresConfirmation = false
            )
        )
        assertTrue(decision.requiresConfirmation)
        assertEquals(RiskLevel.CRITICAL, decision.risk)
    }

    @Test
    fun planInheritsHighestRisk() {
        val registry = ToolRegistry.of(
            object : AgentTool {
                override val spec = ToolSpec("read_tool", "Read")
                override suspend fun execute(call: ToolCall, context: ToolContext) =
                    ToolResult.ok()
            },
            object : AgentTool {
                override val spec = ToolSpec("send_tool", "Send", risk = RiskLevel.HIGH)
                override suspend fun execute(call: ToolCall, context: ToolContext) =
                    ToolResult.ok()
            }
        )
        val plan = Plan(
            goal = "do both",
            steps = listOf(
                PlanStep(0, "read_tool"),
                PlanStep(1, "send_tool")
            )
        )
        val decision = RiskPolicy.evaluatePlan(plan, registry)
        assertEquals(RiskLevel.HIGH, decision.risk)
        assertTrue(decision.requiresConfirmation)
    }
}

class PlanValidatorTest {

    private val registry = ToolRegistry.of(
        object : AgentTool {
            override val spec = ToolSpec(
                "read_tool",
                "Read",
                parameters = listOf(ToolParameter("query", "query", required = true))
            )
            override suspend fun execute(call: ToolCall, context: ToolContext) =
                ToolResult.ok()
        }
    )

    @Test
    fun validPlanPasses() {
        val plan = Plan("goal", listOf(PlanStep(0, "read_tool", mapOf("query" to "x"))))
        assertEquals(PlanValidation.Valid, PlanValidator.validate(plan, registry))
    }

    @Test
    fun blankGoalRejected() {
        val plan = Plan("  ", listOf(PlanStep(0, "read_tool", mapOf("query" to "x"))))
        assertTrue(PlanValidator.validate(plan, registry) is PlanValidation.Invalid)
    }

    @Test
    fun emptyStepsRejected() {
        assertTrue(PlanValidator.validate(Plan("goal", emptyList()), registry) is PlanValidation.Invalid)
    }

    @Test
    fun nonSequentialIndexesRejected() {
        val plan = Plan(
            "goal",
            listOf(
                PlanStep(0, "read_tool", mapOf("query" to "x")),
                PlanStep(2, "read_tool", mapOf("query" to "y"))
            )
        )
        assertTrue(PlanValidator.validate(plan, registry) is PlanValidation.Invalid)
    }

    @Test
    fun unknownToolRejected() {
        val plan = Plan("goal", listOf(PlanStep(0, "unknown_tool")))
        assertTrue(PlanValidator.validate(plan, registry) is PlanValidation.Invalid)
    }

    @Test
    fun invalidArgumentsRejected() {
        val plan = Plan("goal", listOf(PlanStep(0, "read_tool")))
        assertTrue(PlanValidator.validate(plan, registry) is PlanValidation.Invalid)
    }

    @Test
    fun tooManyStepsRejected() {
        val steps = (0..20).map { PlanStep(it, "read_tool", mapOf("query" to "x")) }
        assertTrue(
            PlanValidator.validate(Plan("goal", steps), registry, maxSteps = 5)
                is PlanValidation.Invalid
        )
    }
}

class RecoveryPolicyTest {

    private val lowSpec = ToolSpec("low_tool", "Low")
    private val highSpec = ToolSpec("high_tool", "High", risk = RiskLevel.HIGH)
    private val step = PlanStep(0, "low_tool")

    @Test
    fun retryableLowRiskRetriesUntilCap() {
        val policy = RecoveryPolicy(maxAttemptsPerStep = 2, retryDelayMs = 0)
        val first = policy.decide(step, lowSpec, 1, ToolResult.fail("temporary", retryable = true))
        assertTrue(first is RecoveryAction.Retry)
        assertEquals(2, (first as RecoveryAction.Retry).attempt)

        val second = policy.decide(step, lowSpec, 2, ToolResult.fail("temporary", retryable = true))
        assertTrue(second is RecoveryAction.Abort)
    }

    @Test
    fun highRiskNeverRetries() {
        val policy = RecoveryPolicy(maxAttemptsPerStep = 5, retryDelayMs = 0)
        val action = policy.decide(
            PlanStep(0, "high_tool"),
            highSpec,
            1,
            ToolResult.fail("temporary", retryable = true)
        )
        assertTrue(action is RecoveryAction.AskUser)
    }

    @Test
    fun nonRetryableLowRiskAborts() {
        val policy = RecoveryPolicy()
        val action = policy.decide(step, lowSpec, 1, ToolResult.fail("permanent"))
        assertTrue(action is RecoveryAction.Abort)
    }
}
