package com.airi.assistant.connector.mcp.remote

import org.json.JSONArray
import org.json.JSONObject

/** One tool argument the server wants mirrored into an `Mcp-Param-{name}` header (2026-07-28). */
internal data class McpParamHeader(val name: String, val path: List<String>) {
    fun value(arguments: JSONObject?): String? {
        var node: JSONObject = arguments ?: return null
        for (key in path.dropLast(1)) node = node.optJSONObject(key) ?: return null
        val raw = node.opt(path.last())
        return if (raw == null || raw === JSONObject.NULL) null else raw.toString()
    }

    companion object {
        private const val KEY = "x-mcp-header"
        private val TOKEN = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
        private val PRIMITIVES = setOf("string", "integer", "boolean")

        /** Null means the schema breaks the annotation rules and the tool must be dropped. */
        fun parse(schema: JSONObject?): List<McpParamHeader>? {
            if (schema == null) return emptyList()
            val found = mutableListOf<McpParamHeader>()
            var valid = true
            fun walk(node: JSONObject, path: List<String>) {
                val properties = node.optJSONObject("properties") ?: return
                for (key in properties.keys()) {
                    val child = properties.optJSONObject(key) ?: continue
                    if (child.has(KEY)) {
                        val name = child.optString(KEY)
                        if (!TOKEN.matches(name) || child.optString("type") !in PRIMITIVES) valid = false
                        found += McpParamHeader(name, path + key)
                    }
                    walk(child, path + key)
                }
            }
            walk(schema, emptyList())
            // An annotation anywhere outside a pure `properties` chain invalidates the tool.
            if (annotations(schema) != found.size) valid = false
            if (found.map { it.name.lowercase() }.toSet().size != found.size) valid = false
            return found.takeIf { valid }
        }

        private fun annotations(node: Any?): Int = when (node) {
            is JSONObject -> node.keys().asSequence().sumOf { key ->
                (if (key == KEY && node.opt(key) is String) 1 else 0) + annotations(node.opt(key))
            }
            is JSONArray -> (0 until node.length()).sumOf { annotations(node.opt(it)) }
            else -> 0
        }

        /** Plain ASCII passes through; anything else uses the specification's Base64 sentinel. */
        fun encode(value: String): String {
            val plain = value.all { it == '\t' || it.code in 0x20..0x7E } && value == value.trim() &&
                !(value.startsWith("=?base64?") && value.endsWith("?="))
            return if (plain) value
            else "=?base64?" + java.util.Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8)) + "?="
        }
    }
}
