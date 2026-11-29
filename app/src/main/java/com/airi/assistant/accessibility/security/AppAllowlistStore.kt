package com.airi.assistant.accessibility.security

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * SharedPreferences-backed [AppAllowlist.Store]. Reads are served from an in-memory snapshot, so
 * the accessibility event path never touches the disk after the first load.
 */
class AppAllowlistStore private constructor(context: Context) : AppAllowlist.Store {

    data class Snapshot(
        val mode: AppAllowlist.Mode = AppAllowlist.Mode.ASK_FIRST,
        val allowed: Set<String> = emptySet(),
        val blocked: Set<String> = emptySet(),
    )

    private val appContext = context.applicationContext
    private val lock = Any()
    private val prefs by lazy { appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val _state: MutableStateFlow<Snapshot> by lazy { MutableStateFlow(load()) }

    val state: StateFlow<Snapshot> get() = _state.asStateFlow()

    /** Loads the snapshot; call from a background thread at start-up so the first event is instant. */
    fun warm() {
        _state.value
    }

    override val mode: AppAllowlist.Mode get() = _state.value.mode
    override fun isUserAllowed(packageName: String): Boolean = packageName.lowercase() in _state.value.allowed
    override fun isUserBlocked(packageName: String): Boolean = packageName.lowercase() in _state.value.blocked

    override fun allow(packageName: String) = mutate(packageName) { cur, pkg ->
        cur.copy(allowed = cur.allowed + pkg, blocked = cur.blocked - pkg)
    }

    override fun block(packageName: String) = mutate(packageName) { cur, pkg ->
        cur.copy(allowed = cur.allowed - pkg, blocked = cur.blocked + pkg)
    }

    fun setMode(mode: AppAllowlist.Mode) {
        synchronized(lock) {
            _state.value = _state.value.copy(mode = mode)
            persist(_state.value)
        }
    }

    private fun mutate(raw: String, change: (Snapshot, String) -> Snapshot) {
        val pkg = raw.trim().lowercase()
        if (pkg.isEmpty() || pkg.length > MAX_PACKAGE_LENGTH) return
        synchronized(lock) {
            _state.value = change(_state.value, pkg)
            persist(_state.value)
        }
    }

    private fun load(): Snapshot = Snapshot(
        mode = runCatching { AppAllowlist.Mode.valueOf(prefs.getString(KEY_MODE, null).orEmpty()) }
            .getOrDefault(AppAllowlist.Mode.ASK_FIRST),
        allowed = prefs.getStringSet(KEY_ALLOWED, emptySet()).orEmpty().toSet(),
        blocked = prefs.getStringSet(KEY_BLOCKED, emptySet()).orEmpty().toSet(),
    )

    private fun persist(snapshot: Snapshot) {
        prefs.edit()
            .putString(KEY_MODE, snapshot.mode.name)
            .putStringSet(KEY_ALLOWED, HashSet(snapshot.allowed))
            .putStringSet(KEY_BLOCKED, HashSet(snapshot.blocked))
            .apply()
    }

    companion object {
        private const val PREFS = "airi_app_access"
        private const val KEY_MODE = "mode"
        private const val KEY_ALLOWED = "allowed"
        private const val KEY_BLOCKED = "blocked"
        private const val MAX_PACKAGE_LENGTH = 255

        @Volatile private var instance: AppAllowlistStore? = null

        fun get(context: Context): AppAllowlistStore =
            instance ?: synchronized(this) {
                instance ?: AppAllowlistStore(context).also { instance = it }
            }

        /** Idempotent. Installs the store so the gateway enforces the allowlist from the first event. */
        fun install(context: Context): AppAllowlistStore =
            get(context).also { AppAllowlist.store = it }
    }
}
