package com.airi.assistant.connector.oauth.broker

import com.airi.assistant.connector.oauth.engine.OAuthTokenSet
import com.airi.assistant.connector.oauth.engine.OAuthTokenVault
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

sealed interface BrokerOutcome {
    /** [accessToken] is secret: never log it. */
    class Ready(val accessToken: String, val grantedScopes: Set<String>) : BrokerOutcome {
        override fun toString() = "Ready(accessToken=<redacted>, grantedScopes=$grantedScopes)"
    }
    /** The grant is gone (provider said invalid_grant, or a rotated token may be spent): reconnect. */
    data object NeedsReauth : BrokerOutcome
    /** Nothing was lost; try again later. */
    data class Transient(val code: String) : BrokerOutcome
    /** An AIRI/Broker configuration or sign-in problem: NOT a user re-authorization. */
    data class Unavailable(val code: String) : BrokerOutcome
    /** The provider rejected the exchange (e.g. expired code): the user may retry Connect. */
    data class Rejected(val code: String) : BrokerOutcome
    /** The new tokens could not be committed to encrypted storage. NEEDS_REAUTH-class. */
    data object StorageFailed : BrokerOutcome
}

/**
 * Device side of the Broker (plan §0 item 1). Per connection: one operation at a time (mutex),
 * the operation is persisted BEFORE the network call, the sealed result is opened with the
 * one-time device key, the new token set is committed to encrypted storage BEFORE it is
 * acknowledged and handed out, and a lost response is recovered by retrying the same operationId.
 * Guarantee is bounded by provider windows: it is not an absolute guarantee.
 */
class BrokerTokenService(
    private val api: BrokerApi,
    private val keys: BrokerDeviceKeyFactory,
    private val pending: BrokerPendingStore,
    private val vault: OAuthTokenVault,
    private val uid: () -> String?,
    /** Server-issued project identifier; never derive this from local WorkspaceSession.sessionId. */
    private val serverProjectId: () -> String? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
    private val newOperationId: () -> String = { UUID.randomUUID().toString() },
) {
    suspend fun exchange(
        spec: BrokerProviderSpec, connectionKey: String, code: String, codeVerifier: String?, redirectUri: String,
    ): BrokerOutcome = lockFor(connectionKey).withLock {
        val u = uid() ?: return@withLock BrokerOutcome.Unavailable("sign_in_required")
        val fingerprint = BrokerCanonical.fingerprint(code)
        val existing = pending.load(KIND_EXCHANGE, connectionKey)
            ?.takeIf { it.uid == u && it.provider == spec.connectorId && it.fingerprint == fingerprint && isFresh(it) }
        val op = existing ?: PendingBrokerOperation(
            kind = KIND_EXCHANGE, provider = spec.connectorId, connectionId = connectionKey, uid = u,
            operationId = newOperationId(), fingerprint = fingerprint, deviceKey = keys.generate().serialize(),
            createdAtMs = clock(), code = code, codeVerifier = codeVerifier, redirectUri = redirectUri,
        ).also { if (!pending.save(it)) return@withLock BrokerOutcome.StorageFailed }
        drive(spec, connectionKey, op)
    }

    /** Re-drives a persisted exchange (after a kill or a lost response); null when none is pending. */
    suspend fun resumeExchange(spec: BrokerProviderSpec, connectionKey: String): BrokerOutcome? = lockFor(connectionKey).withLock {
        val u = uid() ?: return@withLock null
        val op = pending.load(KIND_EXCHANGE, connectionKey)?.takeIf { it.uid == u && it.provider == spec.connectorId } ?: return@withLock null
        if (!isFresh(op)) { pending.clear(KIND_EXCHANGE, connectionKey); return@withLock null }
        drive(spec, connectionKey, op)
    }

    suspend fun validAccessToken(spec: BrokerProviderSpec, connectionKey: String): BrokerOutcome =
        lockFor(connectionKey).withLock {
            val now = clock()
            // A waiter that arrives after another refresh finished re-reads the vault and reuses it.
            val current = vault.read(connectionKey) ?: return@withLock BrokerOutcome.NeedsReauth
            if (current.isAccessValid(now)) return@withLock BrokerOutcome.Ready(current.accessToken, current.grantedScopes)
            if (spec.noRefresh || !current.canRefresh(now)) return@withLock BrokerOutcome.NeedsReauth
            val u = uid() ?: return@withLock BrokerOutcome.Unavailable("sign_in_required")
            val fingerprint = BrokerCanonical.fingerprint(current.refreshToken!!)

            var op = pending.load(KIND_REFRESH, connectionKey)
            if (op != null) {
                val sameGrant = op.uid == u && op.provider == spec.connectorId && op.fingerprint == fingerprint
                val age = now - op.createdAtMs
                op = when {
                    !sameGrant -> null                                  // belongs to an older token
                    age <= RESULT_TTL_MS -> op                          // same operationId: replay or clean retry
                    !op.ambiguous || !spec.rotatesRefreshToken -> null  // nothing can have been spent
                    // Ambiguous attempt, rotating token, sealed result expired: it may be spent already.
                    else -> { pending.clear(KIND_REFRESH, connectionKey); return@withLock BrokerOutcome.NeedsReauth }
                }
            }
            val active = op ?: PendingBrokerOperation(
                kind = KIND_REFRESH, provider = spec.connectorId, connectionId = connectionKey, uid = u,
                operationId = newOperationId(), fingerprint = fingerprint, deviceKey = keys.generate().serialize(), createdAtMs = now,
            ).also { if (!pending.save(it)) return@withLock BrokerOutcome.StorageFailed } // no durable record: do not spend the token
            drive(spec, connectionKey, active)
        }

    /** Best-effort provider revoke, then ALWAYS clear local credentials and pending state. */
    suspend fun revoke(spec: BrokerProviderSpec, connectionKey: String) = lockFor(connectionKey).withLock {
        val tokens = vault.read(connectionKey)
        if (tokens != null && uid() != null) {
            val token = tokens.refreshToken ?: tokens.accessToken
            runCatching { serverProjectId()?.let { api.revoke(it, spec.connectorId, connectionKey, token, if (tokens.refreshToken != null) "refresh_token" else "access_token") } }
        }
        vault.clear(connectionKey)
        pending.clear(KIND_REFRESH, connectionKey)
        pending.clear(KIND_EXCHANGE, connectionKey)
    }

    private suspend fun drive(spec: BrokerProviderSpec, key: String, op: PendingBrokerOperation): BrokerOutcome {
        val deviceKey = keys.restore(op.deviceKey)
            ?: return abandon(op, spec, "device_key_lost")
        val publicKey = deviceKey.publicKeyB64Url
        val call = if (op.kind == KIND_EXCHANGE) {
            api.exchange(
                serverProjectId() ?: return abandon(op, spec, "server_project_required"),
                op.provider, op.operationId, key, op.code ?: return abandon(op, spec, "pending_incomplete"),
                op.codeVerifier, op.redirectUri ?: return abandon(op, spec, "pending_incomplete"), publicKey,
            )
        } else {
            val current = vault.read(key)?.takeIf { it.canRefresh(clock()) }
            if (current == null || BrokerCanonical.fingerprint(current.refreshToken!!) != op.fingerprint) {
                pending.clear(op.kind, key); return BrokerOutcome.Transient("pending_superseded")
            }
            api.refresh(serverProjectId() ?: return abandon(op, spec, "server_project_required"), op.provider, op.operationId, key, current.refreshToken!!, publicKey)
        }
        return when (call) {
            is BrokerCall.Success -> commit(spec, key, op, deviceKey, call.value)
            is BrokerCall.Failure -> mapFailure(spec, key, op, call)
        }
    }

    private suspend fun commit(
        spec: BrokerProviderSpec, key: String, op: PendingBrokerOperation, deviceKey: BrokerDeviceKey, sealed: BrokerSealedResult,
    ): BrokerOutcome {
        val info = BrokerCanonical.sealInfo(op.kind, op.uid, serverProjectId() ?: return abandon(op, spec, "server_project_required"), op.provider, key, op.operationId, op.fingerprint)
        val plain = runCatching { Base64.getUrlDecoder().decode(sealed.sealedB64Url) }.getOrNull()
            ?.let { deviceKey.open(it, info) }
            ?: return abandon(op, spec, "seal_open_failed")
        val previous = if (op.kind == KIND_REFRESH) vault.read(key) else null
        val tokens = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull()
            ?.let { OAuthTokenSet.fromTokenResponse(it, clock(), previous) }
            ?: return abandon(op, spec, "token_response_malformed")
        // Persist BEFORE acknowledging or handing out the access token.
        repeat(PERSIST_ATTEMPTS) {
            if (vault.write(key, tokens)) {
                pending.clear(op.kind, key)
                runCatching { serverProjectId()?.let { api.ack(it, op.operationId, op.provider, key) } } // best effort: server copy also expires (<= 15 min)
                return BrokerOutcome.Ready(tokens.accessToken, tokens.grantedScopes)
            }
        }
        return BrokerOutcome.StorageFailed // pending kept: a retry within the TTL replays the same sealed result
    }

    private fun mapFailure(spec: BrokerProviderSpec, key: String, op: PendingBrokerOperation, f: BrokerCall.Failure): BrokerOutcome = when (f.code) {
        "grant_rejected" -> { pending.clear(op.kind, key); if (op.kind == KIND_EXCHANGE) BrokerOutcome.Rejected(f.code) else BrokerOutcome.NeedsReauth }
        "token_exchange_rejected", "invalid_code", "invalid_code_verifier" -> { pending.clear(op.kind, key); BrokerOutcome.Rejected(f.code) }
        "seal_failed" -> abandon(op, spec, f.code)
        "operation_conflict" -> { pending.clear(op.kind, key); BrokerOutcome.Transient(f.code) }
        "provider_rejected_client", "provider_not_configured", "provider_not_enabled", "redirect_not_allowed",
        "broker_auth_rejected", "sign_in_required", "refresh_unsupported", "broker_request_rejected" -> {
            pending.clear(op.kind, key); BrokerOutcome.Unavailable(f.code)
        }
        else -> {
            // Retryable or unknown: keep the SAME operation so the retry replays instead of re-spending.
            if (f.ambiguous && !op.ambiguous) pending.save(op.copy(ambiguous = true))
            BrokerOutcome.Transient(f.code)
        }
    }

    /** The result cannot be recovered. A rotating token may be spent => NEEDS_REAUTH, else a plain failure. */
    private fun abandon(op: PendingBrokerOperation, spec: BrokerProviderSpec, code: String): BrokerOutcome {
        pending.clear(op.kind, op.connectionId)
        return if (op.kind == KIND_REFRESH && spec.rotatesRefreshToken) BrokerOutcome.NeedsReauth else BrokerOutcome.Transient(code)
    }

    private fun isFresh(op: PendingBrokerOperation) = clock() - op.createdAtMs <= RESULT_TTL_MS

    companion object {
        const val KIND_EXCHANGE = "exchange"
        const val KIND_REFRESH = "refresh"
        /** Server keeps a sealed result at most this long. */
        const val RESULT_TTL_MS = 15 * 60 * 1000L
        private const val PERSIST_ATTEMPTS = 3
        /** Process-wide: two service instances must never refresh one connection concurrently. */
        private val locks = ConcurrentHashMap<String, Mutex>()
        private fun lockFor(key: String) = locks.getOrPut(key) { Mutex() }
    }
}
