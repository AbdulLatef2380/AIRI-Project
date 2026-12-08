package com.airi.assistant.ai.remote

import android.content.Context
import android.content.SharedPreferences
import com.airi.assistant.execution.security.SecureApiKeyStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object RemoteModelRegistry {

    sealed interface InitializationState {
        object NotStarted : InitializationState
        object Initializing : InitializationState
        object Ready : InitializationState
        data class Failed(val reasonCode: String) : InitializationState
    }

    private val mutableInitializationState = MutableStateFlow<InitializationState>(InitializationState.NotStarted)
    val initializationState: StateFlow<InitializationState> = mutableInitializationState.asStateFlow()
    val isReady: Boolean get() = mutableInitializationState.value == InitializationState.Ready

    private const val PREFS_NAME = "airi_remote_models"
    private const val KEY_MODELS  = "remote_models_json"
    private const val KEY_ACTIVE  = "active_remote_model_id"

    private lateinit var prefs: SharedPreferences
    private lateinit var keyStore: SecureApiKeyStore

    @Synchronized
    fun init(context: Context) {
        if (isReady) return
        mutableInitializationState.value = InitializationState.Initializing
        try {
            prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            keyStore = SecureApiKeyStore(context.applicationContext)
            migrateApiKeysToEncryptedStore()
            migrateStaleModelNames()
            mutableInitializationState.value = InitializationState.Ready
        } catch (failure: Exception) {
            mutableInitializationState.value = InitializationState.Failed(failure.javaClass.simpleName)
            throw failure
        }
    }

    /**
     * Moves legacy plaintext keys from the model registry to encrypted storage.
     * The registry then retains endpoint metadata only. Re-running this migration
     * is safe because redacted entries no longer contain a key value.
     */
    private fun migrateApiKeysToEncryptedStore() {
        val serialized = prefs.getString(KEY_MODELS, "[]") ?: "[]"
        val legacyModels = parseList(serialized)
        val keyedModels = legacyModels.filter { it.apiKey.isNotBlank() }
        if (keyedModels.isEmpty()) return

        keyedModels.forEach { model ->
            keyStore.saveCustomEndpointKey(model.id, model.apiKey)
        }
        val redacted = legacyModels.map { it.copy(apiKey = "") }
        prefs.edit().putString(KEY_MODELS, serializeList(redacted)).apply()
        android.util.Log.i("AIRI_Registry", "Migrated remoteKeyCount=${keyedModels.size}")
    }

    /**
     * One-time idempotent migration: replace retired OpenRouter Gemini 2.0 IDs
     * with the current free route in every persisted [RemoteModel] entry.
     *
     * Runs synchronously inside [init] before any caller can read the registry.
     * Safe to call on subsequent launches — exits immediately if no stale entries exist.
     */
    private fun migrateStaleModelNames() {
        val staleIds = setOf(
            "google/gemini-2.0-flash-001",
            "google/gemini-2.0-flash-exp:free"
        )
        val replacement = "qwen/qwen3.8-27b:free"
        val list = readAll()
        // B-07: Skip custom user-defined endpoints; only migrate first-party model names.
        val affected = list.filter { it.name in staleIds && !it.isCustomEndpoint }
        if (affected.isEmpty()) return
        val migrated = list.map { m ->
            if (m.name in staleIds && !m.isCustomEndpoint) m.copy(name = replacement) else m
        }
        prefs.edit().putString(KEY_MODELS, serializeList(migrated)).apply()
        android.util.Log.i("AIRI_Registry",
            "migrateStaleModelNames: replaced retired Gemini IDs → $replacement in ${affected.size} entry(s): " +
            affected.joinToString { it.id })
    }

    fun getAll(): List<RemoteModel> {
        if (!isReady) return emptyList()
        return readAll()
    }

    private fun readAll(): List<RemoteModel> {
        val json = prefs.getString(KEY_MODELS, "[]") ?: "[]"
        return parseList(json).map { model ->
            model.copy(apiKey = keyStore.getCustomEndpointKey(model.id).orEmpty())
        }
    }

    fun add(model: RemoteModel) {
        if (!isReady) return
        val list = getAll().toMutableList()
        list.removeAll { it.id == model.id }
        if (model.apiKey.isBlank()) {
            keyStore.clearCustomEndpointKey(model.id)
        } else {
            keyStore.saveCustomEndpointKey(model.id, model.apiKey)
        }
        list.add(model.copy(apiKey = ""))
        prefs.edit().putString(KEY_MODELS, serializeList(list)).apply()
    }

    fun remove(modelId: String) {
        if (!isReady) return
        val list = getAll().filter { it.id != modelId }
        keyStore.clearCustomEndpointKey(modelId)
        prefs.edit().putString(KEY_MODELS, serializeList(list)).apply()
        if (getActiveId() == modelId) clearActive()
    }

    fun getActiveId(): String = if (isReady) prefs.getString(KEY_ACTIVE, "") ?: "" else ""

    fun setActive(modelId: String): Boolean {
        if (!isReady) return false
        return when (RemoteModelSelectionPolicy.decide(
            availableIds = getAll().mapTo(mutableSetOf()) { it.id },
            requestedId = modelId,
        )) {
            is RemoteModelSelectionPolicy.Decision.Select -> {
                prefs.edit().putString(KEY_ACTIVE, modelId).apply()
                true
            }
            RemoteModelSelectionPolicy.Decision.RejectBlank,
            RemoteModelSelectionPolicy.Decision.RejectUnknown -> {
                android.util.Log.w("AIRI_Registry", "Rejected remote model selection")
                false
            }
        }
    }

    fun clearActive() {
        if (!isReady) return
        prefs.edit().remove(KEY_ACTIVE).apply()
    }

    fun getActive(): RemoteModel? =
        getAll().firstOrNull { it.id == getActiveId() }

    private fun serializeList(list: List<RemoteModel>): String {
        val sb = StringBuilder("[")
        list.forEachIndexed { i, m ->
            if (i > 0) sb.append(",")
            sb.append("{")
            sb.append("\"id\":\"${m.id}\",")
            sb.append("\"name\":\"${m.name.replace("\"","\\\"")}\",")
            sb.append("\"serverUrl\":\"${m.serverUrl.replace("\"","\\\"")}\",")
            sb.append("\"isActive\":${m.isActive},")
            // B-07: persist isCustomEndpoint so migration guards survive app restart.
            // Without this, the field reloads as false (default), making every custom
            // endpoint vulnerable to stale-name migration on the NEXT launch.
            sb.append("\"isCustomEndpoint\":${m.isCustomEndpoint}")
            sb.append("}")
        }
        sb.append("]")
        return sb.toString()
    }

    private fun parseList(json: String): List<RemoteModel> {
        return runCatching {
            val models = mutableListOf<RemoteModel>()
            var idx = json.indexOf('{')
            while (idx >= 0 && idx < json.length) {
                val end = json.indexOf('}', idx)
                if (end < 0) break
                val obj = json.substring(idx + 1, end)
                models.add(parseObject(obj))
                idx = json.indexOf('{', end + 1)
            }
            models
        }.getOrElse { emptyList() }
    }

    private fun parseObject(obj: String): RemoteModel {
        fun field(name: String): String {
            val key  = "\"$name\":"
            val start = obj.indexOf(key)
            if (start < 0) return ""
            val after = obj.indexOf(":", start) + 1
            val trimmed = obj.substring(after).trimStart()
            return if (trimmed.startsWith("\"")) {
                val s = trimmed.indexOf("\"") + 1
                val e = findEnd(trimmed, s)
                trimmed.substring(s, e).replace("\\\"", "\"")
            } else {
                trimmed.split(",", "}").first().trim()
            }
        }
        return RemoteModel(
            id               = field("id"),
            name             = field("name"),
            serverUrl        = field("serverUrl"),
            apiKey           = field("apiKey"),
            isActive         = field("isActive") == "true",
            // B-07: default false for models persisted before this field was added.
            isCustomEndpoint = field("isCustomEndpoint") == "true"
        )
    }

    private fun findEnd(s: String, start: Int): Int {
        var i = start
        while (i < s.length) {
            when {
                s[i] == '\\' -> i += 2
                s[i] == '"'  -> return i
                else         -> i++
            }
        }
        return s.length
    }
}
