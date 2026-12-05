package com.airi.assistant.agent.loop.tool

import com.airi.assistant.domain.tool.ArgumentSpec
import com.airi.assistant.domain.tool.ToolSpec

/** Converts the exposed runtime schema into the canonical domain contract. */
object ToolSpecAdapter {
    fun fromSchema(schema: ToolSchema): ToolSpec = ToolSpec(
        id = schema.name,
        arguments = schema.parameters.map { (name, parameter) ->
            ArgumentSpec(
                name = name,
                type = parameter.type.toArgumentType(),
                required = parameter.required,
                constraints = ArgumentSpec.Constraints(
                    minLength = parameter.minLength,
                    maxLength = parameter.maxLength,
                    minNumber = parameter.minInt,
                    maxNumber = parameter.maxInt,
                    minDecimal = parameter.minNumber,
                    maxDecimal = parameter.maxNumber,
                    allowedValues = parameter.allowedValues,
                    allowedSchemes = parameter.allowedSchemes.map { it.lowercase() }.toSet(),
                ),
            )
        },
        capability = schema.name,
        risk = if (schema.dangerous) ToolSpec.Risk.SIDE_EFFECT else ToolSpec.Risk.READ,
        privacy = if (schema.category == ToolSchema.Category.EXTERNAL) {
            ToolSpec.PrivacyBoundary.CLOUD_ALLOWED
        } else {
            ToolSpec.PrivacyBoundary.LOCAL_ONLY
        },
        // `dangerous` describes exposure risk, not consent. Private drafts,
        // artifacts, and bounded workspace writes may be marked risky while
        // still executing under durable sandbox admission without a generic
        // confirmation dialog. Approval is derived from the action contract.
        requiresConfirmation = schema.actionClass != ToolSchema.ActionClass.READ ||
            schema.sideEffectPolicy == ToolSchema.SideEffectPolicy.REQUIRES_USER_CONFIRMATION,
        idempotent = schema.actionClass == ToolSchema.ActionClass.READ &&
            schema.sideEffectPolicy == ToolSchema.SideEffectPolicy.READ_ONLY,
        handlerKey = schema.name,
    )

    private fun String.toArgumentType(): ArgumentSpec.Type = when (lowercase()) {
        "int", "integer" -> ArgumentSpec.Type.INTEGER
        "number", "decimal", "float", "double" -> ArgumentSpec.Type.NUMBER
        "boolean", "bool" -> ArgumentSpec.Type.BOOLEAN
        "url", "uri" -> ArgumentSpec.Type.URL
        "date" -> ArgumentSpec.Type.DATE
        "enum" -> ArgumentSpec.Type.ENUM
        else -> ArgumentSpec.Type.STRING
    }
}
