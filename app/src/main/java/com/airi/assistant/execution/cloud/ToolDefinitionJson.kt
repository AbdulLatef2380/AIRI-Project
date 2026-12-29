package com.airi.assistant.execution.cloud

import com.airi.assistant.execution.ExecutionRequest

/** Provider-neutral tool declaration serializer helpers. */
internal object ToolDefinitionJson {
    private val stepLabel = ExecutionRequest.ToolParameter(
        name = com.airi.assistant.agent.loop.tool.TextToolCallProtocol.STEP_LABEL,
        type = "string",
        description = "A few words in the user's language saying what this call does, shown in the activity log.",
        required = false,
    )

    fun openAiFunction(definition: ExecutionRequest.ToolDefinition): String = buildString {
        append("{\"type\":\"function\",\"function\":{")
        append("\"name\":").append(q(definition.name))
        append(",\"description\":").append(q(definition.description))
        append(",\"parameters\":").append(parameters(definition, uppercaseType = false))
        append("}}")
    }

    fun anthropicTool(definition: ExecutionRequest.ToolDefinition): String = buildString {
        append("{\"name\":").append(q(definition.name))
        append(",\"description\":").append(q(definition.description))
        append(",\"input_schema\":").append(parameters(definition, uppercaseType = false))
        append("}")
    }

    fun openAiResponseFunction(definition: ExecutionRequest.ToolDefinition): String = buildString {
        append("{\"type\":\"function\",\"name\":").append(q(definition.name))
        append(",\"description\":").append(q(definition.description))
        append(",\"parameters\":").append(parameters(definition, uppercaseType = false))
        append(",\"strict\":false}")
    }

    fun geminiDeclaration(definition: ExecutionRequest.ToolDefinition): String = buildString {
        append("{\"name\":").append(q(definition.name))
        append(",\"description\":").append(q(definition.description))
        append(",\"parameters\":").append(parameters(definition, uppercaseType = true))
        append("}")
    }

    private fun parameters(definition: ExecutionRequest.ToolDefinition, uppercaseType: Boolean): String = buildString {
        append("{\"type\":").append(q(if (uppercaseType) "OBJECT" else "object"))
        append(",\"properties\":{")
        // Offered on every tool so the activity log can say what a call does. Local models do not
        // get it: their contract is text and every line costs context.
        val offered = if (definition.parameters.any { it.name == stepLabel.name }) {
            definition.parameters
        } else definition.parameters + stepLabel
        offered.forEachIndexed { index, parameter ->
            if (index > 0) append(",")
            append(q(parameter.name)).append(":").append(parameterSchema(parameter, uppercaseType))
        }
        append("}")
        val required = definition.parameters.filter { it.required }.map { it.name }
        if (required.isNotEmpty()) {
            append(",\"required\":[")
            required.forEachIndexed { index, name ->
                if (index > 0) append(",")
                append(q(name))
            }
            append("]")
        }
        append("}")
    }

    private fun parameterSchema(parameter: ExecutionRequest.ToolParameter, uppercaseType: Boolean): String = buildString {
        append("{\"type\":").append(q(if (uppercaseType) {
            SchemaTypeNormalizer.geminiType(parameter.type)
        } else {
            SchemaTypeNormalizer.jsonSchemaType(parameter.type)
        }))
        if (parameter.description.isNotBlank()) append(",\"description\":").append(q(parameter.description))
        if (parameter.enumValues.isNotEmpty()) {
            append(",\"enum\":[")
            parameter.enumValues.forEachIndexed { index, value ->
                if (index > 0) append(",")
                append(q(value))
            }
            append("]")
        }
        val normalizedType = SchemaTypeNormalizer.jsonSchemaType(parameter.type)
        if (normalizedType == "array") {
            append(",\"items\":")
            append(parameter.items?.let { parameterSchema(it, uppercaseType) } ?: parameterSchema(
                ExecutionRequest.ToolParameter(name = "item", type = "string"),
                uppercaseType,
            ))
        }
        if (normalizedType == "object") {
            append(",\"properties\":{")
            parameter.properties.forEachIndexed { index, property ->
                if (index > 0) append(",")
                append(q(property.name)).append(":").append(parameterSchema(property, uppercaseType))
            }
            append("}")
            val required = parameter.properties.filter { it.required }.map { it.name }
            if (required.isNotEmpty()) {
                append(",\"required\":[")
                required.forEachIndexed { index, name ->
                    if (index > 0) append(",")
                    append(q(name))
                }
                append("]")
            }
        }
        append("}")
    }

    fun q(value: String): String = buildString {
        append('"')
        value.forEach { c ->
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }
}
