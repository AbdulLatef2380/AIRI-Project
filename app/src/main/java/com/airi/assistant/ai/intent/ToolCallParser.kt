package com.airi.assistant.ai.intent

import org.json.JSONObject

data class ToolCall(
    val toolName: String,
    val params: Map<String, String>,
    val id: String = "",
    /** The model's own few words for this call. Display only; never an argument. */
    val label: String? = null,
    /** What the model tells the user before this call: what it found and what it does next. Display only. */
    val note: String? = null,
)

object ToolCallParser {

    fun parse(modelOutput: String): ToolCall? {
        val trimmed = modelOutput.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        return try {
            val json = JSONObject(trimmed)
            val toolName = json.optString("tool", "").takeIf { it.isNotBlank() } ?: return null
            val paramsJson = json.optJSONObject("params") ?: JSONObject()
            val params = mutableMapOf<String, String>()
            for (key in paramsJson.keys()) {
                params[key] = paramsJson.optString(key, "")
            }
            ToolCall(toolName, params, json.optString("id", ""))
        } catch (e: Exception) {
            null
        }
    }
}
