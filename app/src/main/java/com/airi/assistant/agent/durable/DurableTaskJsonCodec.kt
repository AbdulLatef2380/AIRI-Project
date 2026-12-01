package com.airi.assistant.agent.durable

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import java.lang.reflect.Type

/**
 * Versioned JSON interchange codec for the current local task store.
 * Legacy root arrays remain readable; all new writes use a versioned envelope
 * so a later Room import can validate and migrate records deterministically.
 */
class DurableTaskJsonCodec(private val gson: Gson = Gson()) {
    fun encode(tasks: List<DurableTask>): String = gson.toJson(
        DurableTaskFileDocument(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            tasks = tasks.map(DurableTask::withDeserializationDefaults)
        )
    )

    fun decode(json: String): List<DurableTask> {
        val root = JsonParser.parseString(json)
        val tasks = when {
            root.isJsonArray -> gson.fromJson<List<DurableTask>>(root, TASK_LIST_TYPE).orEmpty()
            root.isJsonObject -> {
                val document = root.asJsonObject
                // The first envelope writer shipped without a schemaVersion. Treat
                // that shape as schema 0 so it can be normalized and rewritten by
                // the current writer instead of permanently blocking persistence.
                val version = document.get("schemaVersion")?.asInt ?: LEGACY_ENVELOPE_SCHEMA_VERSION
                require(version in LEGACY_ENVELOPE_SCHEMA_VERSION..CURRENT_SCHEMA_VERSION) {
                    "Unsupported task document schemaVersion=$version"
                }
                val tasksElement = document.get("tasks")
                    ?: throw IllegalArgumentException("Task document has no tasks collection")
                require(tasksElement.isJsonArray) { "Task document tasks must be an array" }
                gson.fromJson<List<DurableTask>>(tasksElement, TASK_LIST_TYPE).orEmpty()
            }
            else -> throw IllegalArgumentException("Task document root must be an object or legacy array")
        }
        return tasks.map(DurableTask::withDeserializationDefaults)
    }

    companion object {
        const val LEGACY_ENVELOPE_SCHEMA_VERSION = 0
        const val CURRENT_SCHEMA_VERSION = 1
        private val TASK_LIST_TYPE: Type = object : TypeToken<List<DurableTask>>() {}.type
    }
}

private data class DurableTaskFileDocument(
    val schemaVersion: Int,
    val tasks: List<DurableTask>
)
