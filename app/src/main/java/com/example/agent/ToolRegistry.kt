package com.example.agent

/** Result of validating a [ToolCall] against the immutable registry. */
sealed interface ToolValidation {
    data class Valid(val spec: ToolSpec, val call: ToolCall) : ToolValidation
    data class Invalid(val reason: String) : ToolValidation
}

/**
 * Immutable allow-list of tools.
 *
 * There is deliberately no dynamic registration at runtime, no reflection and
 * no generated code. Unknown tools, unknown arguments, oversized values and
 * values outside a declared enum are all rejected before any side effect.
 */
class ToolRegistry private constructor(
    private val tools: Map<String, AgentTool>
) {
    val specs: List<ToolSpec> = tools.values.map { it.spec }.sortedBy { it.id }

    fun spec(toolId: String): ToolSpec? = tools[toolId]?.spec

    fun contains(toolId: String): Boolean = tools.containsKey(toolId)

    fun size(): Int = tools.size

    fun validate(call: ToolCall): ToolValidation {
        val tool = tools[call.toolId]
            ?: return ToolValidation.Invalid("Unknown tool '${call.toolId}'")
        val spec = tool.spec
        val declared = spec.parameters.associateBy { it.name }

        val unknown = call.arguments.keys.firstOrNull { it !in declared }
        if (unknown != null) {
            return ToolValidation.Invalid("Unknown argument '$unknown' for ${spec.id}")
        }

        for (parameter in spec.parameters) {
            val value = call.arguments[parameter.name]
            if (parameter.required && value.isNullOrBlank()) {
                return ToolValidation.Invalid("Missing required argument '${parameter.name}'")
            }
            if (value != null) {
                if (value.length > parameter.maxLength) {
                    return ToolValidation.Invalid(
                        "Argument '${parameter.name}' exceeds ${parameter.maxLength} characters"
                    )
                }
                if (value.contains('\u0000')) {
                    return ToolValidation.Invalid(
                        "Argument '${parameter.name}' contains a NUL character"
                    )
                }
                val allowed = parameter.allowedValues
                if (allowed != null && value !in allowed) {
                    return ToolValidation.Invalid(
                        "Argument '${parameter.name}' must be one of ${allowed.joinToString()}"
                    )
                }
            }
        }

        return ToolValidation.Valid(
            spec = spec,
            call = call.copy(arguments = call.arguments.mapValues { (_, value) -> value.trim() })
        )
    }

    /**
     * Validate then execute. Ordinary tool failures become [ToolResult.fail];
     * coroutine cancellation is always rethrown so a stop request wins over a
     * tool's internal work.
     */
    suspend fun execute(call: ToolCall, context: ToolContext = ToolContext()): ToolResult {
        val valid = validate(call)
        if (valid is ToolValidation.Invalid) return ToolResult.fail(valid.reason)
        val checked = valid as ToolValidation.Valid
        val tool = tools[checked.spec.id]
            ?: return ToolResult.fail("Unknown tool '${checked.spec.id}'")
        return try {
            tool.execute(checked.call, context)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            ToolResult.fail(t.message ?: "Tool '${checked.spec.id}' failed")
        }
    }

    companion object {
        private val ID = Regex("^[a-z][a-z0-9_]{1,63}$")
        private val PARAM = Regex("^[a-z][a-z0-9_]{0,31}$")

        fun of(vararg tools: AgentTool): ToolRegistry {
            val map = LinkedHashMap<String, AgentTool>()
            for (tool in tools) {
                val spec = tool.spec
                require(ID.matches(spec.id)) { "Invalid tool id '${spec.id}'" }
                require(!map.containsKey(spec.id)) { "Duplicate tool id '${spec.id}'" }
                require(spec.parameters.size <= 8) { "Tool '${spec.id}' declares too many parameters" }

                val names = mutableSetOf<String>()
                for (parameter in spec.parameters) {
                    require(PARAM.matches(parameter.name)) {
                        "Invalid parameter '${parameter.name}' in ${spec.id}"
                    }
                    require(names.add(parameter.name)) {
                        "Duplicate parameter '${parameter.name}' in ${spec.id}"
                    }
                    require(parameter.maxLength in 1..4000) {
                        "Parameter '${parameter.name}' maxLength is out of range"
                    }
                }
                map[spec.id] = tool
            }
            return ToolRegistry(map)
        }

        fun empty(): ToolRegistry = ToolRegistry(emptyMap())
    }
}
