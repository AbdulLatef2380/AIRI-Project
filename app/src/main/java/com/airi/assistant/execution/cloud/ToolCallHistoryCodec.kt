package com.airi.assistant.execution.cloud

import org.json.JSONObject

internal object ToolCallHistoryCodec {
    data class Call(
        val name: String,
        val arguments: JSONObject,
        val id: String = "",
        val thoughtSignature: String = "",
    )

    /** Single-call envelope only (`tool_call`). Kept for adapters that model one call per turn. */
    fun parseMarker(content: String): Call? {
        val root = runCatching { JSONObject(content.trim()) }.getOrNull() ?: return null
        val call = root.optJSONObject("tool_call") ?: return null
        return callFrom(call)
    }

    /**
     * Every call of one assistant turn: `tool_call` (one) or `tool_calls` (parallel batch).
     * A parallel batch used to be dropped here, so the provider received the JSON as plain
     * text followed by orphan function responses.
     */
    fun parseMarkers(content: String): List<Call> {
        val root = runCatching { JSONObject(content.trim()) }.getOrNull() ?: return emptyList()
        root.optJSONObject("tool_call")?.let { return listOfNotNull(callFrom(it)) }
        val array = root.optJSONArray("tool_calls") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let(::callFrom)?.let(::add)
            }
        }
    }

    private fun callFrom(call: JSONObject): Call? {
        val name = call.optString("name", "").trim()
        if (name.isBlank()) return null
        return Call(
            name = name,
            arguments = call.optJSONObject("args") ?: JSONObject(),
            id = call.optString("id", ""),
            thoughtSignature = call.optString(NativeToolCallWire.SIGNATURE_KEY, ""),
        )
    }
}
