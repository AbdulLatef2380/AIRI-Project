package com.airi.assistant.connector

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ConnectorAuthManager(
    context: Context,
    /** Null means no server project has been explicitly linked; never fall back to a local id. */
    private val serverProjectId: () -> String? = { null },
) : ConnectorConnectionStateStore {
    private val tag = "ConnectorAuthManager"
    // Lifecycle intent is not a secret, so keep it separately from encrypted
    // credentials. This makes an explicit disconnect survive process restart.
    private val lifecyclePreferences = (context.applicationContext ?: context).getSharedPreferences(
        "connector_lifecycle",
        Context.MODE_PRIVATE
    )

    private val securePreferences: SharedPreferences? = runCatching {
        com.airi.assistant.security.prefs.SecurePrefs.openMigrating(context, "connector_auth_vault").prefs
    }.onFailure {
        Log.e(tag, "Encrypted connector credential storage is unavailable", it)
    }.getOrNull()

    private val _authStates = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val authStates: StateFlow<Map<String, Boolean>> = _authStates.asStateFlow()

    val isSecureStorageAvailable: Boolean
        get() = securePreferences != null

    init {
        refreshAuthStates()
    }

    fun storeToken(
        connectorId: String,
        accessToken: String,
        refreshToken: String? = null,
        expiresAtMs: Long? = null,
        scopes: Set<String> = emptySet(),
    ): Boolean = updateSecurePreferences { editor ->
        editor.putString(key(connectorId, "access_token"), accessToken)
        if (refreshToken != null) editor.putString(key(connectorId, "refresh_token"), refreshToken)
        else editor.remove(key(connectorId, "refresh_token"))
        if (expiresAtMs != null) editor.putLong(key(connectorId, "expires_at"), expiresAtMs)
        else editor.remove(key(connectorId, "expires_at"))
        if (scopes.isNotEmpty()) editor.putStringSet(key(connectorId, "scopes"), scopes)
        else editor.remove(key(connectorId, "scopes"))
    }

    fun getToken(connectorId: String): String? =
        securePreferences?.getString(key(connectorId, "access_token"), null)

    fun getRefreshToken(connectorId: String): String? =
        securePreferences?.getString(key(connectorId, "refresh_token"), null)

    /** Absolute expiry of the stored access token, or null when none/unknown. */
    fun getTokenExpiryMs(connectorId: String): Long? =
        securePreferences?.getLong(key(connectorId, "expires_at"), -1L)?.takeIf { it != -1L }

    fun getTokenScopes(connectorId: String): Set<String> =
        securePreferences?.getStringSet(key(connectorId, "scopes"), emptySet()).orEmpty()

    fun isTokenValid(connectorId: String): Boolean {
        val token = getToken(connectorId) ?: return false
        if (token.isBlank()) return false
        val expiresAtMillis = securePreferences?.getLong(key(connectorId, "expires_at"), -1L) ?: return false
        return expiresAtMillis == -1L || System.currentTimeMillis() < expiresAtMillis
    }

    fun revokeToken(connectorId: String): Boolean = updateSecurePreferences { editor ->
        editor.remove(key(connectorId, "access_token"))
        editor.remove(key(connectorId, "refresh_token"))
        editor.remove(key(connectorId, "expires_at"))
        editor.remove(key(connectorId, "scopes"))
    }

    fun storeCredential(connectorId: String, credentialKey: String, value: String): Boolean =
        updateSecurePreferences { editor ->
            editor.putString(key(connectorId, "cred_$credentialKey"), value)
        }

    fun getCredential(connectorId: String, credentialKey: String): String? =
        securePreferences?.getString(key(connectorId, "cred_$credentialKey"), null)

    fun clearCredential(connectorId: String, credentialKey: String): Boolean =
        updateSecurePreferences { editor ->
            editor.remove(key(connectorId, "cred_$credentialKey"))
        }

    override fun connectedIds(): Set<String> = securePreferences?.all.orEmpty()
        .filter { (storedKey, value) ->
            storedKey.startsWith(CONNECTION_STATE_PREFIX) && value == true &&
                currentScopedPrefix()?.let(storedKey::startsWith) == true
        }
        .keys.mapNotNull { it.substringAfterLast(':', "").takeIf(String::isNotBlank) }
        .filter(String::isNotBlank)
        .toSet()

    override fun setConnected(connectorId: String, connected: Boolean): Boolean {
        require(connectorId.isNotBlank()) { "connectorId must not be blank" }
        return updateSecurePreferences { editor ->
            val stateKey = currentScopedPrefix()?.plus(connectorId) ?: return@updateSecurePreferences
            if (connected) editor.putBoolean(stateKey, true) else editor.remove(stateKey)
        }
    }

    fun isExplicitlyDisconnected(connectorId: String): Boolean =
        lifecyclePreferences.getBoolean("disabled_$connectorId", false)

    fun setExplicitlyDisconnected(connectorId: String, disconnected: Boolean): Boolean {
        val editor = lifecyclePreferences.edit()
        if (disconnected) editor.putBoolean("disabled_$connectorId", true)
        else editor.remove("disabled_$connectorId")
        val lifecycleSaved = editor.commit()
        val connectionCleared = if (disconnected) setConnected(connectorId, false) else true
        return lifecycleSaved && connectionCleared
    }

    private fun updateSecurePreferences(update: (SharedPreferences.Editor) -> Unit): Boolean {
        val preferences = securePreferences ?: return false
        val editor = preferences.edit()
        update(editor)
        val committed = editor.commit()
        if (committed) refreshAuthStates()
        return committed
    }

    private fun key(connectorId: String, field: String): String = "auth_${connectorId}_$field"

    private fun currentScopedPrefix(): String? = serverProjectId()
        ?.trim()
        ?.takeIf { SAFE_PROJECT_ID.matches(it) }
        ?.let { "$CONNECTION_STATE_PREFIX$it:" }

    private companion object {
        const val CONNECTION_STATE_PREFIX = "connector_connected:"
        val SAFE_PROJECT_ID = Regex("^[A-Za-z0-9._~-]{1,128}$")
    }

    private fun refreshAuthStates() {
        val preferences = securePreferences ?: run {
            _authStates.value = emptyMap()
            return
        }
        val connectorIds = preferences.all.keys
            .filter { it.endsWith("_access_token") }
            .map { it.removePrefix("auth_").removeSuffix("_access_token") }
        _authStates.value = connectorIds.associateWith(::isTokenValid)
    }
}
