package com.airi.assistant.connector.oauth.broker

import com.airi.assistant.auth.SecureStorage
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * An in-flight Broker operation, persisted BEFORE the network call so a process kill or a lost
 * response can be recovered by retrying the SAME operationId (the Broker then replays its sealed
 * result instead of touching the provider again). Holds the one-time device key and, for an
 * exchange, the authorization code: it must only ever live in encrypted storage.
 */
data class PendingBrokerOperation(
    val kind: String,
    val provider: String,
    val connectionId: String,
    val uid: String,
    val operationId: String,
    val fingerprint: String,
    val deviceKey: String,
    val createdAtMs: Long,
    /** True when the request may have reached the provider without an answer arriving. */
    val ambiguous: Boolean = false,
    val code: String? = null,
    val codeVerifier: String? = null,
    val redirectUri: String? = null,
) {
    override fun toString() = "PendingBrokerOperation(kind=$kind, provider=$provider, operationId=$operationId, secrets=<redacted>)"

    fun toJson(): String = JSONObject().apply {
        put("k", kind); put("p", provider); put("c", connectionId); put("u", uid); put("o", operationId)
        put("f", fingerprint); put("d", deviceKey); put("t", createdAtMs); put("a", ambiguous)
        code?.let { put("code", it) }; codeVerifier?.let { put("cv", it) }; redirectUri?.let { put("ru", it) }
    }.toString()

    companion object {
        fun fromJson(json: String): PendingBrokerOperation? = runCatching {
            val o = JSONObject(json)
            PendingBrokerOperation(
                kind = o.getString("k"), provider = o.getString("p"), connectionId = o.getString("c"), uid = o.getString("u"),
                operationId = o.getString("o"), fingerprint = o.getString("f"), deviceKey = o.getString("d"),
                createdAtMs = o.getLong("t"), ambiguous = o.optBoolean("a", false),
                code = o.optString("code").takeIf { it.isNotEmpty() },
                codeVerifier = o.optString("cv").takeIf { it.isNotEmpty() },
                redirectUri = o.optString("ru").takeIf { it.isNotEmpty() },
            )
        }.getOrNull()
    }
}

interface BrokerPendingStore {
    fun load(kind: String, connectionId: String): PendingBrokerOperation?
    /** True only when the value is durably stored (encrypted). */
    fun save(op: PendingBrokerOperation): Boolean
    fun clear(kind: String, connectionId: String)
}

class InMemoryBrokerPendingStore : BrokerPendingStore {
    private val map = ConcurrentHashMap<String, PendingBrokerOperation>()
    override fun load(kind: String, connectionId: String) = map["$kind:$connectionId"]
    override fun save(op: PendingBrokerOperation): Boolean { map["${op.kind}:${op.connectionId}"] = op; return true }
    override fun clear(kind: String, connectionId: String) { map.remove("$kind:$connectionId") }
}

/** Backed by [SecureStorage] (encrypted). When the keystore is unavailable nothing is written. */
class SecureStorageBrokerPendingStore(private val storage: () -> SecureStorage?) : BrokerPendingStore {
    private fun key(kind: String, connectionId: String) = "broker_pending_${kind}_$connectionId"
    override fun load(kind: String, connectionId: String): PendingBrokerOperation? =
        runCatching { storage()?.getBrokerSecret(key(kind, connectionId)) }.getOrNull()?.let(PendingBrokerOperation::fromJson)
    override fun save(op: PendingBrokerOperation): Boolean =
        runCatching { storage()?.saveBrokerSecret(key(op.kind, op.connectionId), op.toJson()) ?: false }.getOrDefault(false)
    override fun clear(kind: String, connectionId: String) {
        runCatching { storage()?.clearBrokerSecret(key(kind, connectionId)) }
    }
}
