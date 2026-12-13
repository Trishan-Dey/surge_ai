package com.example.agent.tools

import com.example.agent.AgentMemory
import com.example.agent.AgentTool
import com.example.agent.MemoryTier
import com.example.agent.RiskLevel
import com.example.agent.ToolCall
import com.example.agent.ToolContext
import com.example.agent.ToolParameter
import com.example.agent.ToolResult
import com.example.agent.ToolSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Safe smoke-test tool: returns the text it was given. */
class EchoTool : AgentTool {
    override val spec = ToolSpec(
        id = "tool_echo",
        description = "Repeat the supplied text back. Used to test the agent loop safely.",
        risk = RiskLevel.LOW,
        parameters = listOf(
            ToolParameter(
                name = "text",
                description = "Text to echo",
                required = true,
                maxLength = 500
            )
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult =
        ToolResult.ok(call.arguments["text"].orEmpty())
}

/** Read-only clock tool. No network, no device capability, no side effects. */
class CurrentTimeTool(
    private val now: () -> Long = System::currentTimeMillis
) : AgentTool {
    override val spec = ToolSpec(
        id = "time_now",
        description = "Return the current local date and time.",
        risk = RiskLevel.LOW
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val format = SimpleDateFormat(
            "EEEE, d MMMM yyyy, HH:mm:ss z",
            Locale.getDefault()
        )
        return ToolResult.ok(format.format(Date(now())))
    }
}

/** Store a note in the in-memory tiered store. */
class RememberMemoryTool(private val memory: AgentMemory) : AgentTool {
    override val spec = ToolSpec(
        id = "memory_remember",
        description = "Store a durable note in memory.",
        risk = RiskLevel.LOW,
        parameters = listOf(
            ToolParameter(
                name = "key",
                description = "Short key; derived from the value when omitted",
                required = false,
                maxLength = 80
            ),
            ToolParameter(
                name = "value",
                description = "Value to remember",
                required = true,
                maxLength = 1000
            ),
            ToolParameter(
                name = "tier",
                description = "Memory tier",
                required = false,
                allowedValues = TIER_VALUES
            )
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val value = call.arguments.getValue("value")
        val key = call.arguments["key"]?.takeIf { it.isNotBlank() } ?: deriveKey(value)
        val tier = parseTier(call.arguments["tier"]) ?: MemoryTier.CONVERSATION
        val ttl = if (tier == MemoryTier.TEMPORARY) 24L * 60L * 60L * 1000L else null
        memory.remember(tier, key, value, ttl)
        return ToolResult.ok("Remembered '$key' in ${tier.name.lowercase()} memory.")
    }
}

/** Look up notes from the in-memory tiered store. */
class RecallMemoryTool(private val memory: AgentMemory) : AgentTool {
    override val spec = ToolSpec(
        id = "memory_recall",
        description = "Look up notes previously stored in memory.",
        risk = RiskLevel.LOW,
        parameters = listOf(
            ToolParameter(
                name = "query",
                description = "What to look for",
                required = true,
                maxLength = 200
            ),
            ToolParameter(
                name = "tier",
                description = "Restrict to a tier",
                required = false,
                allowedValues = TIER_VALUES
            )
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val tier = parseTier(call.arguments["tier"])
        val results = memory.recall(call.arguments.getValue("query"), tier)
        if (results.isEmpty()) return ToolResult.ok("No matching memories.")
        val rendered = results.joinToString("\n") {
            "- [${it.tier.name.lowercase()}] ${it.key}: ${it.value}"
        }
        return ToolResult.ok(rendered.take(4000))
    }
}

/** Delete a memory. Destructive, so it always needs confirmation. */
class ForgetMemoryTool(private val memory: AgentMemory) : AgentTool {
    override val spec = ToolSpec(
        id = "memory_forget",
        description = "Delete a stored memory. Destructive, so it needs confirmation.",
        risk = RiskLevel.MEDIUM,
        requiresConfirmation = true,
        parameters = listOf(
            ToolParameter(
                name = "key",
                description = "Key to forget",
                required = true,
                maxLength = 80
            ),
            ToolParameter(
                name = "tier",
                description = "Restrict to a tier",
                required = false,
                allowedValues = TIER_VALUES
            )
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val key = call.arguments.getValue("key")
        val tier = parseTier(call.arguments["tier"])
        return if (memory.forget(key, tier)) {
            ToolResult.ok("Forgot '$key'.")
        } else {
            ToolResult.ok("No memory named '$key'.")
        }
    }
}

private val TIER_VALUES = setOf(
    "profile", "conversation", "task", "skill", "temporary"
)

private fun parseTier(raw: String?): MemoryTier? = raw?.let { value ->
    MemoryTier.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
}

private fun deriveKey(value: String): String {
    val slug = value.take(40)
        .trim()
        .replace(Regex("[^a-zA-Z0-9]+"), "_")
        .trim('_')
    return slug.ifBlank { "note" }.take(80)
}
