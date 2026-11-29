package com.airi.assistant.auth

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Encrypted storage for OAuth tokens, API keys and device-binding secrets.
 *
 * ──  hardening ──────────────────────────────────────────────────────
 * Previous behavior: if EncryptedSharedPreferences failed to initialise (corrupt
 * keystore, locked device, etc.) the class silently dropped to plaintext
 * SharedPreferences — meaning tokens and API keys were written to a
 * world-readable-by-app file in plain text without any visible signal.
 *
 * New behavior:
 *   • If encryption fails, we fall back to an *in-memory only* prefs
 *     implementation. Reads return null and writes are dropped at process end.
 *   • [isEncrypted] reports the live state. UI surfaces (Settings, Connectors)
 *     can read it to warn the user that integrations cannot be persisted on
 *     this device until the keystore is restored.
 *   • Plaintext disk writes are never attempted.
 *
 * ── Public surface ────────────────────────────────────────────────────────────
 * All existing call sites (saveGithubToken, getLlmKey, disconnect, …) continue
 * to compile and run unchanged. The only addition is the [isEncrypted] property.
 */
class SecureStorage(context: Context) {

    data class IntegrationConnections(
        val github: Boolean = false,
        val google: Boolean = false,
        val telegram: Boolean = false
    )

    private val _integrationConnections = MutableStateFlow(IntegrationConnections())
    val integrationConnections: StateFlow<IntegrationConnections> = _integrationConnections.asStateFlow()

    /**
     * True when the underlying store is EncryptedSharedPreferences.
     * False when the keystore-backed implementation failed to initialise and
     * we are running on the in-memory fallback.
     */
    val isEncrypted: Boolean

    private val prefs: SharedPreferences

    /**
     * True when the encrypted file was unreadable (key invalidated / file corrupt) and was deleted
     * and recreated empty (audit 2.2). Stored tokens are gone, so the UI should ask the user to
     * sign in again. Cleared with [acknowledgeRecovery].
     */
    private val _recoveredFromCorruption = MutableStateFlow(false)
    val recoveredFromCorruption: StateFlow<Boolean> = _recoveredFromCorruption.asStateFlow()

    fun acknowledgeRecovery() { _recoveredFromCorruption.value = false }

    init {
        var encrypted = false
        prefs = try {
            val real = createEncryptedPrefs(context)
            encrypted = true
            real
        } catch (first: Exception) {
            if (isUnrecoverableKeyOrFileError(first)) {
                // Corrupt file or permanently invalid keystore key: nothing stored can be decrypted
                // anyway. Delete the file and the master key, then rebuild once.
                Log.e("SecureStorage", "Encrypted store unreadable (${first.javaClass.simpleName}); resetting it")
                runCatching { resetEncryptedStore(context) }
                try {
                    val rebuilt = createEncryptedPrefs(context)
                    encrypted = true
                    _recoveredFromCorruption.value = true
                    rebuilt
                } catch (second: Exception) {
                    Log.e("SecureStorage", "Rebuild failed; IN-MEMORY only. Cause: ${second.message}")
                    InMemorySharedPreferences()
                }
            } else {
                // Possibly transient (e.g. locked device). Never delete data for that; never write plaintext.
                Log.e(
                    "SecureStorage",
                    "EncryptedSharedPreferences init failed; falling back to IN-MEMORY only " +
                        "(no plaintext disk writes). Cause: ${first.message}"
                )
                InMemorySharedPreferences()
            }
        }
        isEncrypted = encrypted
        publishIntegrationConnections()
    }

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        // Audit 2.2: Tink-backed store; migrates the legacy EncryptedSharedPreferences file once.
        val result = com.airi.assistant.security.prefs.SecurePrefs.openMigrating(context, PREFS_FILE)
        if (result.legacyUnreadable) _recoveredFromCorruption.value = true
        return result.prefs
    }

    private fun resetEncryptedStore(context: Context) {
        context.deleteSharedPreferences(PREFS_FILE) // legacy file, if the migration never completed
        com.airi.assistant.security.prefs.SecurePrefs.reset(context, PREFS_FILE)
        // The shared Keystore master key is intentionally NOT deleted: other stores' keysets are
        // wrapped by it and would become unreadable.
    }

    private fun publishIntegrationConnections() {
        _integrationConnections.value = IntegrationConnections(
            github = safeRead(false) { prefs.getBoolean(KEY_GITHUB_CONNECTED, false) },
            google = safeRead(false) { prefs.getBoolean(KEY_GOOGLE_CONNECTED, false) },
            telegram = safeRead(false) { prefs.getBoolean(KEY_TELEGRAM_CONNECTED, false) }
        )
    }

    /**
     * Keystore keys can be invalidated by lock-screen/restore transitions. A
     * credential store must fail closed in that state: callers see no secret
     * and the app remains usable instead of crashing during cold start.
     */
    private inline fun <T> safeRead(default: T, read: () -> T): T =
        runCatching { read() }.getOrElse {
            Log.e("SecureStorage", "Encrypted store read unavailable; denying credential access")
            default
        }

    /**
     * Safe writer for EncryptedSharedPreferences:
     *   • Drops writes when the key is blank (the underlying Tink layer
     *     refuses empty keys with an opaque exception).
     *   • Removes the entry instead of storing an empty / blank value
     *     (some EncryptedSharedPreferences implementations crash on "" too).
     *   • Catches and swallows any backing-store exception so a single bad
     *     entry can never crash the Settings screen.
     */
    private fun SharedPreferences.Editor.safePutString(key: String, value: String?): SharedPreferences.Editor {
        if (key.isBlank()) {
            Log.w("SecureStorage", "safePutString: ignored blank key")
            return this
        }
        return try {
            if (value.isNullOrBlank()) remove(key) else putString(key, value)
        } catch (t: Throwable) {
            Log.w("SecureStorage", "safePutString($key) failed: ${t.message}")
            this
        }
    }

    // ─── GitHub ────────────────────────────────────────────────────────────────

    fun saveGithubToken(token: String) =
        prefs.edit().safePutString(KEY_GITHUB_TOKEN, token).apply()

    fun getGithubToken(): String? = safeRead(null) { prefs.getString(KEY_GITHUB_TOKEN, null) }

    fun saveGithubConnected(connected: Boolean, username: String = "") {
        prefs.edit()
            .putBoolean(KEY_GITHUB_CONNECTED, connected)
            .safePutString(KEY_GITHUB_USERNAME, username)
            .putLong(KEY_GITHUB_UPDATED, System.currentTimeMillis())
            .apply()
        publishIntegrationConnections()
    }

    fun isGithubConnected(): Boolean = safeRead(false) { prefs.getBoolean(KEY_GITHUB_CONNECTED, false) }
    fun getGithubUsername(): String = safeRead("") { prefs.getString(KEY_GITHUB_USERNAME, "") ?: "" }
    fun getGithubUpdated(): Long = safeRead(0L) { prefs.getLong(KEY_GITHUB_UPDATED, 0L) }

    // ─── Telegram ──────────────────────────────────────────────────────────────

    fun saveTelegramToken(token: String) =
        prefs.edit().safePutString(KEY_TELEGRAM_TOKEN, token).apply()

    fun getTelegramToken(): String? = safeRead(null) { prefs.getString(KEY_TELEGRAM_TOKEN, null) }

    fun clearTelegramToken() = prefs.edit().remove(KEY_TELEGRAM_TOKEN).apply()

    fun saveTelegramConnected(connected: Boolean, username: String = "") {
        prefs.edit()
            .putBoolean(KEY_TELEGRAM_CONNECTED, connected)
            .safePutString(KEY_TELEGRAM_USERNAME, username)
            .putLong(KEY_TELEGRAM_UPDATED, System.currentTimeMillis())
            .apply()
        publishIntegrationConnections()
    }

    fun isTelegramConnected(): Boolean = safeRead(false) { prefs.getBoolean(KEY_TELEGRAM_CONNECTED, false) }
    fun getTelegramUsername(): String = safeRead("") { prefs.getString(KEY_TELEGRAM_USERNAME, "") ?: "" }
    fun getTelegramUpdated(): Long = safeRead(0L) { prefs.getLong(KEY_TELEGRAM_UPDATED, 0L) }

    // ─── Google ────────────────────────────────────────────────────────────────

    fun saveGoogleConnected(connected: Boolean, email: String = "") {
        prefs.edit()
            .putBoolean(KEY_GOOGLE_CONNECTED, connected)
            .safePutString(KEY_GOOGLE_EMAIL, email)
            .putLong(KEY_GOOGLE_UPDATED, System.currentTimeMillis())
            .apply()
        publishIntegrationConnections()
    }

    /** Legacy identity-token access retained only to clear pre-authorization data. */
    fun clearGoogleIdToken() =
        prefs.edit().remove(KEY_GOOGLE_ID_TOKEN).apply()

    fun getGoogleIdToken(): String? = safeRead(null) { prefs.getString(KEY_GOOGLE_ID_TOKEN, null) }
    fun isGoogleConnected(): Boolean = safeRead(false) { prefs.getBoolean(KEY_GOOGLE_CONNECTED, false) }
    fun getGoogleEmail(): String? = safeRead(null) { prefs.getString(KEY_GOOGLE_EMAIL, null) }
    fun getGoogleUpdated(): Long = safeRead(0L) { prefs.getLong(KEY_GOOGLE_UPDATED, 0L) }

    /** Persist only the granted scope names per Google product surface, never short-lived bearer tokens. */
    fun saveGoogleSurfaceScopes(surfaceId: String, scopes: Set<String>): Boolean {
        require(surfaceId.isNotBlank()) { "surfaceId must not be blank" }
        val key = googleSurfaceScopesKey(surfaceId)
        val editor = prefs.edit()
        if (scopes.isEmpty()) editor.remove(key) else editor.putStringSet(key, scopes.toSet())
        return editor.commit()
    }

    fun getGoogleSurfaceScopes(surfaceId: String): Set<String> =
        if (surfaceId.isBlank()) emptySet() else safeRead(emptySet<String>()) {
            prefs.getStringSet(googleSurfaceScopesKey(surfaceId), emptySet()).orEmpty().toSet()
        }

    fun getGoogleSurfaceGrants(): Map<String, Set<String>> = safeRead(emptySet<String>()) { prefs.all.keys }
        .filter { it.startsWith(KEY_GOOGLE_SURFACE_SCOPES_PREFIX) }
        .mapNotNull { key ->
            val surfaceId = key.removePrefix(KEY_GOOGLE_SURFACE_SCOPES_PREFIX).takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            getGoogleSurfaceScopes(surfaceId).takeIf { it.isNotEmpty() }?.let { surfaceId to it }
        }
        .toMap()

    fun clearGoogleSurfaceGrant(surfaceId: String): Boolean {
        require(surfaceId.isNotBlank()) { "surfaceId must not be blank" }
        return prefs.edit().remove(googleSurfaceScopesKey(surfaceId)).commit()
    }

    fun clearGoogleSurfaceGrants(): Boolean {
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(KEY_GOOGLE_SURFACE_SCOPES_PREFIX) }.forEach { key -> editor.remove(key) }
        return editor.commit()
    }

    private fun googleSurfaceScopesKey(surfaceId: String) = KEY_GOOGLE_SURFACE_SCOPES_PREFIX + surfaceId

    // ─── LLM provider API keys ─────────────────────────────────────────────────

    fun saveLlmKey(provider: String, key: String) =
        prefs.edit().safePutString(llmKeyPrefName(provider), key).apply()

    fun getLlmKey(provider: String): String? =
        safeRead(null) { prefs.getString(llmKeyPrefName(provider), null) }

    fun clearLlmKey(provider: String) =
        prefs.edit().remove(llmKeyPrefName(provider)).apply()

    private fun llmKeyPrefName(provider: String): String =
        "llm_key_${provider.lowercase()}"

    // ─── Device binding ────────────────────────────────────────────────────────

    fun saveDeviceFingerprint(fp: String) =
        prefs.edit().safePutString(KEY_DEVICE_FP, fp).apply()

    fun getDeviceFingerprint(): String? = safeRead(null) { prefs.getString(KEY_DEVICE_FP, null) }

    fun clearDeviceFingerprint() =
        prefs.edit().remove(KEY_DEVICE_FP).apply()

    fun saveInstallUuid(uuid: String) =
        prefs.edit().safePutString(KEY_INSTALL_UUID, uuid).apply()

    fun getInstallUuid(): String? = safeRead(null) { prefs.getString(KEY_INSTALL_UUID, null) }

    // ─── Skill secrets ────────────────────────────────────────────────────────

    /**
     * Store a skill-owned secret only in the encrypted store. Unlike legacy
     * convenience setters this API reports failure and never treats the
     * in-memory fallback as durable storage.
     */
    fun saveSkillSecret(skillId: String, secretId: String, value: String): Boolean {
        val key = skillSecretKey(skillId, secretId) ?: return false
        if (!isEncrypted || value.isBlank()) return false
        return runCatching {
            prefs.edit().putString(key, value).commit() &&
                prefs.getString(key, null) == value
        }.getOrDefault(false)
    }

    /** Secret values are returned only to trusted adapters, never to UI/model code. */
    fun getSkillSecret(skillId: String, secretId: String): String? {
        val key = skillSecretKey(skillId, secretId) ?: return null
        if (!isEncrypted) return null
        return safeRead(null) { prefs.getString(key, null) }
    }

    fun hasSkillSecret(skillId: String, secretId: String): Boolean =
        !getSkillSecret(skillId, secretId).isNullOrBlank()

    fun clearSkillSecret(skillId: String, secretId: String): Boolean {
        val key = skillSecretKey(skillId, secretId) ?: return false
        if (!isEncrypted) return false
        return runCatching { prefs.edit().remove(key).commit() && !prefs.contains(key) }
            .getOrDefault(false)
    }

    /** Internal broker namespace for scoped SecretVault entries (not LLM keys). */
    fun saveBrokerSecret(storageName: String, value: String): Boolean {
        val key = brokerSecretKey(storageName) ?: return false
        if (!isEncrypted || value.isBlank()) return false
        return runCatching {
            prefs.edit().putString(key, value).commit() && prefs.getString(key, null) == value
        }.getOrDefault(false)
    }

    fun getBrokerSecret(storageName: String): String? {
        val key = brokerSecretKey(storageName) ?: return null
        if (!isEncrypted) return null
        return safeRead(null) { prefs.getString(key, null) }
    }

    fun clearBrokerSecret(storageName: String): Boolean {
        val key = brokerSecretKey(storageName) ?: return false
        if (!isEncrypted) return false
        return runCatching { prefs.edit().remove(key).commit() && !prefs.contains(key) }
            .getOrDefault(false)
    }

    private fun skillSecretKey(skillId: String, secretId: String): String? {
        val skill = skillId.trim().lowercase()
        val secret = secretId.trim().uppercase()
        if (!SKILL_ID_PATTERN.matches(skill) || !SKILL_SECRET_ID_PATTERN.matches(secret)) return null
        return "$KEY_SKILL_SECRET_PREFIX$skill:$secret"
    }

    private fun brokerSecretKey(storageName: String): String? =
        storageName.trim().takeIf { BROKER_STORAGE_NAME_PATTERN.matches(it) }
            ?.let { "$KEY_BROKER_SECRET_PREFIX$it" }

    // ─── Generic integration token store (Notion + future integrations) ─

    /**
     * Store a Personal Access Token (PAT) for the given integration ID.
     * Stored under the key "integration_token_{id}" in AES256-GCM encrypted prefs.
     *
     * @param integrationId  e.g. "notion", "linear", "zapier"
     * @param token          The PAT / integration secret. Blank value removes the entry.
     */
    fun saveIntegrationToken(integrationId: String, token: String) =
        prefs.edit().safePutString(integrationTokenKey(integrationId), token).apply()

    /**
     * Retrieve the stored token for the given integration, or null if not set.
     */
    fun getIntegrationToken(integrationId: String): String? =
        safeRead(null) { prefs.getString(integrationTokenKey(integrationId), null) }

    /**
     * Clear the stored token for the given integration (disconnect).
     */
    fun clearIntegrationToken(integrationId: String): Boolean =
        prefs.edit().remove(integrationTokenKey(integrationId)).commit()

    private fun integrationTokenKey(id: String): String = "integration_token_${id.lowercase()}"

    // ─── GDPR full wipe ────────────────────────────────────────────────────────

    /**
     * Atomically clear ALL stored credentials and tokens.
     *
     * Called exclusively by [com.airi.assistant.domain.auth.DataDeletionCoordinator]
     * during GDPR account deletion (Step 5 — CREDENTIAL_WIPE). Covers:
     *   - GitHub / Telegram / Google OAuth tokens and connection flags
     *   - LLM provider API keys (openai, anthropic, gemini, and future providers)
     *   - Device fingerprint and install UUID
     *   - All integration Personal Access Tokens (Notion, Linear, Zapier, etc.)
     *
     * Uses [SharedPreferences.Editor.clear] so the wipe is atomic with respect
     * to the prefs file — partial writes cannot leave the store in an
     * inconsistent state. If the backing store is [InMemorySharedPreferences]
     * (keystore failure fallback), clear() is a no-op beyond process death,
     * which is acceptable since in-memory data does not survive reinstall.
     */
    fun clearAll() {
        prefs.edit().clear().apply()
        com.airi.assistant.vault.SecretVault.revokeAllCapabilities()
        Log.i("SecureStorage", "AIRI GDPR_CREDENTIAL_WIPE_COMPLETE")
    }

    // ─── Generic disconnect ────────────────────────────────────────────────────

    fun disconnect(id: String): Boolean {
        val editor = when (id) {
            "github" -> prefs.edit()
                .putBoolean(KEY_GITHUB_CONNECTED, false)
                .remove(KEY_GITHUB_TOKEN)
                .remove(KEY_GITHUB_USERNAME)
                .putLong(KEY_GITHUB_UPDATED, System.currentTimeMillis())

            "telegram" -> prefs.edit()
                .putBoolean(KEY_TELEGRAM_CONNECTED, false)
                .remove(KEY_TELEGRAM_TOKEN)
                .remove(KEY_TELEGRAM_USERNAME)
                .putLong(KEY_TELEGRAM_UPDATED, System.currentTimeMillis())

            "google" -> prefs.edit().also { editor ->
                prefs.all.keys.filter { it.startsWith(KEY_GOOGLE_SURFACE_SCOPES_PREFIX) }.forEach { key -> editor.remove(key) }
            }
                .putBoolean(KEY_GOOGLE_CONNECTED, false)
                .remove(KEY_GOOGLE_EMAIL)
                .remove(KEY_GOOGLE_ID_TOKEN)
                .putLong(KEY_GOOGLE_UPDATED, System.currentTimeMillis())

            "openai", "anthropic", "gemini" -> return clearLlmKey(id).let { true }
            else -> return clearIntegrationToken(id)   // covers "notion" and future integrations
        }
        val committed = editor.commit()
        if (committed) publishIntegrationConnections()
        return committed
    }

    companion object {
        private const val PREFS_FILE = "airi_secure_integrations"
        /** Alias used by androidx.security MasterKey.Builder(context) when no alias is given. */
        private const val MASTER_KEY_ALIAS = "_androidx_security_master_key_"

        private val UNRECOVERABLE_ERRORS = setOf(
            "AEADBadTagException",
            "BadPaddingException",
            "InvalidKeyException",
            "KeyPermanentlyInvalidatedException",
            "UnrecoverableKeyException",
            "InvalidProtocolBufferException",
        )

        /**
         * True when [error] (or any cause) means the stored ciphertext can never be decrypted again:
         * a bad authentication tag, an invalidated/missing key, or a corrupt keyset. Transient
         * failures such as a locked device are NOT matched, so they never trigger data deletion.
         */
        internal fun isUnrecoverableKeyOrFileError(error: Throwable): Boolean {
            var cur: Throwable? = error
            var depth = 0
            while (cur != null && depth++ < 8) {
                if (cur.javaClass.simpleName in UNRECOVERABLE_ERRORS) return true
                cur = cur.cause
            }
            return false
        }

        private const val KEY_DEVICE_FP        = "device_fingerprint"
        private const val KEY_INSTALL_UUID     = "install_uuid"

        private const val KEY_GITHUB_TOKEN     = "github_token"
        private const val KEY_GITHUB_CONNECTED = "github_connected"
        private const val KEY_GITHUB_USERNAME  = "github_username"
        private const val KEY_GITHUB_UPDATED   = "github_updated"

        private const val KEY_TELEGRAM_TOKEN     = "telegram_token"
        private const val KEY_TELEGRAM_CONNECTED = "telegram_connected"
        private const val KEY_TELEGRAM_USERNAME  = "telegram_username"
        private const val KEY_TELEGRAM_UPDATED   = "telegram_updated"

        private const val KEY_GOOGLE_CONNECTED = "google_connected"
        private const val KEY_GOOGLE_EMAIL     = "google_email"
        private const val KEY_GOOGLE_ID_TOKEN  = "google_id_token"
        private const val KEY_GOOGLE_UPDATED   = "google_updated"
        private const val KEY_GOOGLE_SURFACE_SCOPES_PREFIX = "google_surface_scopes:"
        private const val KEY_SKILL_SECRET_PREFIX = "skill_secret:"
        private const val KEY_BROKER_SECRET_PREFIX = "secret_broker_"
        private val SKILL_ID_PATTERN = Regex("[a-z0-9][a-z0-9_.-]{0,63}")
        private val SKILL_SECRET_ID_PATTERN = Regex("[A-Z0-9][A-Z0-9_.-]{0,63}")
        private val BROKER_STORAGE_NAME_PATTERN = Regex("[A-Za-z0-9_.:-]{1,256}")
    }
}

/**
 * Process-lifetime, in-memory SharedPreferences fallback used when the
 * EncryptedSharedPreferences master key cannot be initialised.
 *
 * Discards everything when the process dies. This is intentional: a user with
 * a broken keystore should re-connect their integrations rather than have
 * tokens silently persisted in plaintext.
 *
 * Thread safety: backed by a synchronized map; commit/apply are no-ops past
 * the in-memory mutation.
 */
private class InMemorySharedPreferences : SharedPreferences {
    private val map: MutableMap<String, Any?> = java.util.concurrent.ConcurrentHashMap()
    private val listeners = mutableSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun getAll(): MutableMap<String, *> = HashMap(map)
    override fun getString(key: String?, defValue: String?): String? =
        (map[key] as? String) ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun edit(): SharedPreferences.Editor = MemEditor()
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners.add(l)
    }
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners.remove(l)
    }

    private inner class MemEditor : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor =
            apply { pending[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
            apply { pending[key] = values }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor =
            apply { pending[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor =
            apply { pending[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor =
            apply { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor =
            apply { pending[key] = value }
        override fun remove(key: String): SharedPreferences.Editor =
            apply { removals.add(key); pending.remove(key) }
        override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            if (clearAll) map.clear()
            for (k in removals) map.remove(k)
            for ((k, v) in pending) {
                if (v == null) map.remove(k) else map[k] = v
            }
        }
    }
}
