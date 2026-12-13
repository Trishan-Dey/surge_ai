package com.example.agent

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRegistryTest {

    private class FakeTool(
        override val spec: ToolSpec,
        private val result: ToolResult = ToolResult.ok("ok")
    ) : AgentTool {
        var calls = 0
        override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
            calls++
            return result
        }
    }

    private val echoSpec = ToolSpec(
        id = "tool_echo",
        description = "Echo",
        parameters = listOf(
            ToolParameter("text", "text", required = true, maxLength = 10),
            ToolParameter("mode", "mode", allowedValues = setOf("a", "b"))
        )
    )

    @Test
    fun duplicateIdsRejected() {
        val tool = FakeTool(echoSpec)
        val failed = runCatching { ToolRegistry.of(tool, tool) }.isFailure
        assertTrue(failed)
    }

    @Test
    fun invalidIdRejected() {
        val failed = runCatching {
            ToolRegistry.of(FakeTool(ToolSpec("Bad Id", "nope")))
        }.isFailure
        assertTrue(failed)
    }

    @Test
    fun unknownToolRejected() {
        val registry = ToolRegistry.of(FakeTool(echoSpec))
        val validation = registry.validate(ToolCall("missing_tool"))
        assertTrue(validation is ToolValidation.Invalid)
    }

    @Test
    fun unknownArgumentRejected() {
        val registry = ToolRegistry.of(FakeTool(echoSpec))
        val validation = registry.validate(
            ToolCall("tool_echo", mapOf("text" to "hi", "evil" to "x"))
        )
        assertTrue(validation is ToolValidation.Invalid)
    }

    @Test
    fun missingRequiredArgumentRejected() {
        val registry = ToolRegistry.of(FakeTool(echoSpec))
        assertTrue(registry.validate(ToolCall("tool_echo")) is ToolValidation.Invalid)
        assertTrue(
            registry.validate(ToolCall("tool_echo", mapOf("text" to "   ")))
                is ToolValidation.Invalid
        )
    }

    @Test
    fun oversizedArgumentRejected() {
        val registry = ToolRegistry.of(FakeTool(echoSpec))
        val validation = registry.validate(
            ToolCall("tool_echo", mapOf("text" to "x".repeat(11)))
        )
        assertTrue(validation is ToolValidation.Invalid)
    }

    @Test
    fun enumArgumentRejectedOutsideAllowedSet() {
        val registry = ToolRegistry.of(FakeTool(echoSpec))
        assertTrue(
            registry.validate(ToolCall("tool_echo", mapOf("text" to "hi", "mode" to "c")))
                is ToolValidation.Invalid
        )
    }

    @Test
    fun validCallIsTrimmed() {
        val registry = ToolRegistry.of(FakeTool(echoSpec))
        val validation = registry.validate(
            ToolCall("tool_echo", mapOf("text" to "  hello  ", "mode" to "a"))
        )
        assertTrue(validation is ToolValidation.Valid)
        assertEquals("hello", (validation as ToolValidation.Valid).call.arguments["text"])
    }

    @Test
    fun executeRejectsUnknownToolWithoutCallingAnything() = runTest {
        val tool = FakeTool(echoSpec)
        val registry = ToolRegistry.of(tool)
        val result = registry.execute(ToolCall("missing_tool"))
        assertFalse(result.success)
        assertEquals(0, tool.calls)
    }

    @Test
    fun executePassesValidatedArguments() = runTest {
        val tool = FakeTool(echoSpec)
        val registry = ToolRegistry.of(tool)
        val result = registry.execute(ToolCall("tool_echo", mapOf("text" to " hi ")))
        assertTrue(result.success)
        assertEquals(1, tool.calls)
    }

    @Test
    fun executeConvertsThrowableToFailure() = runTest {
        val tool = object : AgentTool {
            override val spec = ToolSpec("throwing_tool", "Throws")
            override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
                error("boom")
            }
        }
        val result = ToolRegistry.of(tool).execute(ToolCall("throwing_tool"))
        assertFalse(result.success)
        assertEquals("boom", result.error)
    }
}
