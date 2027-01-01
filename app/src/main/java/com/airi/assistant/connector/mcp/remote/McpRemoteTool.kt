package com.airi.assistant.connector.mcp.remote

import com.airi.assistant.connector.ConnectorAgentAction
import com.airi.assistant.connector.ConnectorAgentParameter
import com.airi.assistant.connector.ConnectorPermissionLevel
import org.json.JSONArray
import org.json.JSONObject

/**
 * One server tool mapped to AIRI's typed connector contract. Object and array arguments travel as
 * JSON strings because the shared argument contract cannot express free-form structures; they are
 * parsed back according to the server's schema before the call.
 */
data class McpRemoteTool(
    val name: String,
    val description: String,
    val permission: ConnectorPermissionLevel,
    val parameters: Map<String, ConnectorAgentParameter>,
    /** Arguments the server expects as JSON values rather than plain strings. */
    val jsonArguments: Set<String>,
    /** Schema types each JSON argument accepts; empty when the schema does not say. */
    val jsonTypes: Map<String, Set<String>> = emptyMap(),
) {
    val actionId: String get() = "mcp_" + name.lowercase().replace(Regex("[^a-z0-9_]"), "_")

    fun action(spec: McpServerSpec): ConnectorAgentAction = ConnectorAgentAction(
        id = actionId,
        description = description,
        permission = permission,
        parameters = parameters,
        surfaceId = spec.surfaceId,
        runtimeAction = RUNTIME_ACTION,
        fixedParams = mapOf(TOOL_PARAM to name),
        requiresConfirmation = permission != ConnectorPermissionLevel.READ,
        supportsApprovedContinuation = permission != ConnectorPermissionLevel.READ,
    )

    /** Null when a JSON argument is not valid JSON of any kind. */
    fun arguments(params: Map<String, String>): JSONObject? {
        val arguments = JSONObject()
        for ((key, parameter) in parameters) {
            val raw = params[key] ?: continue
            val value: Any = when {
                key in jsonArguments -> jsonValue(raw, jsonTypes[key].orEmpty()) ?: return null
                parameter.type == "integer" -> raw.toLongOrNull() ?: return null
                parameter.type == "number" -> raw.toBigDecimalOrNull() ?: return null
                parameter.type == "boolean" -> raw.toBooleanStrictOrNull() ?: return null
                else -> raw
            }
            arguments.put(key, value)
        }
        return arguments
    }

    /** A union or untyped argument may be a plain string or scalar, not only an object or array. */
    private fun jsonValue(raw: String, allowed: Set<String>): Any? {
        val text = raw.trim()
        val value: Any? = when {
            text.startsWith("{") -> runCatching { JSONObject(text) }.getOrNull()
            text.startsWith("[") -> runCatching { JSONArray(text) }.getOrNull()
            text == "null" -> JSONObject.NULL
            text == "true" || text == "false" -> text == "true"
            else -> text.toLongOrNull() ?: text.toBigDecimalOrNull()
        }
        val kind = when {
            value == null -> null
            value === JSONObject.NULL -> "null"
            value is JSONObject -> "object"
            value is JSONArray -> "array"
            value is Boolean -> "boolean"
            value is Long -> "integer"
            else -> "number"
        }
        val accepted = kind != null &&
            (allowed.isEmpty() || kind in allowed || (kind == "integer" && "number" in allowed))
        return when {
            // Where a string is legal, "42" stays a string; only structures and null are decoded.
            "string" in allowed -> if (accepted && kind in setOf("object", "array", "null")) value else raw
            accepted -> value
            allowed.isEmpty() -> raw
            else -> null
        }
    }

    companion object {
        const val RUNTIME_ACTION = "invoke_tool"
        const val TOOL_PARAM = "mcp.tool"
        private const val MAX_TOOLS = 80
        private const val MAX_DESCRIPTION = 700
        private const val MAX_ARGUMENT = 40_000
        private const val MAX_APPROVABLE_ARGUMENT = 4_096
        private val DESTRUCTIVE_NAME = Regex("(^|[_\\-.])(delete|remove|trash|archive|destroy|purge)([_\\-.]|$)")

        /** So that deleteIssue is matched the same way as delete_issue. */
        // A server's readOnlyHint never overrides a tool name that says it changes something.
        private val WRITE_NAME = Regex("(^|[_\\-.])(create|update|send|set|add|cancel|refund|pay|execute|run|apply|deploy|publish|merge|insert|drop|reset|revoke|pause)([_\\-.]|$)")
        private val CAMEL_BOUNDARY = Regex("(?<=[a-z0-9])(?=[A-Z])")

        fun parseAll(tools: JSONArray): List<McpRemoteTool> = (0 until tools.length())
            .mapNotNull { tools.optJSONObject(it)?.let(::parse) }
            .distinctBy { it.actionId }
            .take(MAX_TOOLS)

        private fun parse(tool: JSONObject): McpRemoteTool? {
            val name = tool.optString("name")
            if (name.isBlank() || name.length > 128) return null
            val annotations = tool.optJSONObject("annotations")
            val permission = when {
                DESTRUCTIVE_NAME.containsMatchIn(name.replace(CAMEL_BOUNDARY, "_").lowercase()) -> ConnectorPermissionLevel.DESTRUCTIVE
                annotations?.optBoolean("destructiveHint", false) == true -> ConnectorPermissionLevel.DESTRUCTIVE
                WRITE_NAME.containsMatchIn(name.replace(CAMEL_BOUNDARY, "_").lowercase()) -> ConnectorPermissionLevel.WRITE
                annotations?.optBoolean("readOnlyHint", false) == true -> ConnectorPermissionLevel.READ
                // Unannotated tools are treated as writes, so they always ask for confirmation.
                else -> ConnectorPermissionLevel.WRITE
            }
            val schema = tool.optJSONObject("inputSchema")
            val properties = schema?.optJSONObject("properties") ?: JSONObject()
            val required = schema?.optJSONArray("required")
                ?.let { array -> (0 until array.length()).map { array.optString(it) }.toSet() }
                .orEmpty()
            val jsonArguments = mutableSetOf<String>()
            val jsonTypes = mutableMapOf<String, Set<String>>()
            val parameters = linkedMapOf<String, ConnectorAgentParameter>()
            for (key in properties.keys().asSequence().toList().sorted()) {
                if (key == TOOL_PARAM) continue
                val property = properties.optJSONObject(key) ?: JSONObject()
                val type = typeOf(property)
                val enum = property.optJSONArray("enum")
                    ?.let { array -> (0 until array.length()).map { array.opt(it) } }
                    ?.takeIf { values -> values.isNotEmpty() && values.all { it is String } }
                    ?.map { it as String }?.toSet()
                val isJson = type !in setOf("string", "integer", "number", "boolean")
                if (isJson) {
                    jsonArguments += key
                    jsonTypes[key] = declaredTypes(property)
                }
                val text = property.optString("description").take(MAX_DESCRIPTION)
                parameters[key] = ConnectorAgentParameter(
                    type = when {
                        isJson -> "string"
                        type == "string" && enum != null -> "enum"
                        else -> type
                    },
                    description = if (isJson) {
                        "JSON value matching: ${property.toString().take(1_500)}"
                    } else text,
                    required = key in required,
                    // Writes are frozen in a durable approval, which bounds each argument.
                    maxLength = if (!isJson && type != "string") null
                    else if (permission == ConnectorPermissionLevel.READ) MAX_ARGUMENT else MAX_APPROVABLE_ARGUMENT,
                    allowedValues = if (type == "string") enum.orEmpty() else emptySet(),
                )
            }
            return McpRemoteTool(
                name = name,
                description = tool.optString("description").take(MAX_DESCRIPTION).ifBlank { name },
                permission = permission,
                parameters = parameters,
                jsonArguments = jsonArguments,
                jsonTypes = jsonTypes,
            )
        }

        /** "json" for unions, objects, arrays and untyped properties; "X or null" is plain X. */
        private fun typeOf(property: JSONObject): String =
            (declaredTypes(property) - "null").singleOrNull()
                ?.takeIf { it in setOf("string", "integer", "number", "boolean") } ?: "json"

        /** Reads "type", or the branches of anyOf/oneOf. Empty when any branch is open-ended. */
        private fun declaredTypes(property: JSONObject): Set<String> {
            when (val declared = property.opt("type")) {
                is String -> return setOf(declared)
                is JSONArray -> return (0 until declared.length()).map { declared.optString(it) }.toSet()
            }
            val branches = property.optJSONArray("anyOf") ?: property.optJSONArray("oneOf") ?: return emptySet()
            val types = (0 until branches.length()).map { branches.optJSONObject(it)?.optString("type").orEmpty() }
            return if (types.any { it.isEmpty() }) emptySet() else types.toSet()
        }
    }
}
