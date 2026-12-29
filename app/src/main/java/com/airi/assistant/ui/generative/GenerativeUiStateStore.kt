package com.airi.assistant.ui.generative

import android.content.Context
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Conversation-scoped state for interactive GenUI blocks.
 *
 * The store deliberately keeps only bounded, user-entered UI state. It does not
 * retain compiled documents or action payloads, and it can therefore be owned by
 * ChatViewModel without retaining provider responses or secrets.
 */
class GenerativeUiStateStore(context: Context? = null, ownerScopeId: String = "default") {
    enum class ActionPhase {
        STAGED, RUNNING, SUCCEEDED, FAILED;

        /**
         * A control stays locked only while its action is in flight or finished. A STAGED action
         * (text parked in the composer, possibly discarded or restored after a restart) and a FAILED
         * one must stay retryable, otherwise a refused tap kills the control for good.
         */
        val locksControl: Boolean get() = this == RUNNING || this == SUCCEEDED
    }

    data class State(
        val selectedIndex: Int = -1,
        val selectedNodeId: String? = null,
        val formValues: Map<String, String> = emptyMap(),
        val submitted: Boolean = false,
        val checkedItems: Map<String, Boolean> = emptyMap(),
        val ratingValues: Map<String, Int> = emptyMap(),
        val approvalPhases: Map<String, ApprovalPhase> = emptyMap(),
    )

    // Access-ordered: the least recently *used* entry is evicted first, so a form
    // the user is still filling in is never displaced by older, idle state.
    private val states = LinkedHashMap<String, State>(16, 0.75f, true)
    private val actions = LinkedHashMap<String, ActionPhase>(16, 0.75f, true)
    private val preferences = context?.applicationContext?.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val stateNamespace = "scope:${ownerScopeId.filter { it.isLetterOrDigit() || it in "-_" }.take(96).ifBlank { "anonymous" }}:"
    private val _actionVersion = MutableStateFlow(0)
    val actionVersion: StateFlow<Int> = _actionVersion

    @Synchronized
    fun state(key: String): State {
        val scopedKey = stateNamespace + key
        states[scopedKey]?.let { return it }
        val restored = restoreSafeState(scopedKey) ?: return State()
        states[scopedKey] = restored
        return restored
    }

    @Synchronized
    fun update(key: String, transform: (State) -> State): State {
        val scopedKey = stateNamespace + key
        val previous = states[scopedKey]
        val next = transform(previous.orEmptyState()).bounded()
        states[scopedKey] = next
        // Only the durable allowlist (checked items, selected index) is written. Typing in a form
        // or dragging a slider changes none of it, and used to rewrite and rescan every stored
        // entry on the main thread for each keystroke.
        if (previous == null || previous.checkedItems != next.checkedItems ||
            previous.selectedIndex != next.selectedIndex
        ) persistSafeState(scopedKey, next)
        while (states.size > MAX_KEYS) {
            val eldest = states.keys.iterator()
            eldest.next()
            eldest.remove()
        }
        return next
    }

    @Synchronized
    fun actionPhase(messageId: String?, actionId: String): ActionPhase? =
        actions[actionKey(messageId, actionId)] ?: restoreActionPhase(messageId, actionId)?.also {
            actions[actionKey(messageId, actionId)] = it
        }

    @Synchronized
    fun setActionPhase(messageId: String?, actionId: String, phase: ActionPhase) {
        val key = actionKey(messageId, actionId)
        actions[key] = phase
        persistActionPhase(key, phase)
        while (actions.size > MAX_ACTIONS) {
            val eldest = actions.keys.iterator()
            eldest.next()
            eldest.remove()
        }
        _actionVersion.value = _actionVersion.value + 1
    }

    @Synchronized
    fun approvalPhase(stateKey: String, approvalId: String): ApprovalPhase? =
        state(stateKey).approvalPhases[approvalId]

    /** UI projection only; DurableTaskManager remains the authority for decisions. */
    @Synchronized
    fun setApprovalPhase(stateKey: String, approvalId: String, phase: ApprovalPhase) {
        update(stateKey) { current ->
            current.copy(approvalPhases = current.approvalPhases + (approvalId to phase))
        }
        _actionVersion.value = _actionVersion.value + 1
    }

    /**
     * Moves what the person did on the streaming draft (ticks, typed values, selected rows) to
     * the finished message, then clears the draft.
     */
    @Synchronized
    fun adoptDraft(messageId: String) {
        if (messageId.isBlank()) return
        val from = stateNamespace + messagePrefix(DRAFT_MESSAGE_ID)
        val drafts = states.entries.filter { it.key.startsWith(from) }.map { it.key to it.value }
        // A button already used on the draft stays used on the finished message.
        actions.entries.filter { it.key.startsWith(from) }.map { it.key to it.value }.forEach { (key, phase) ->
            val target = stateNamespace + messagePrefix(messageId) + key.removePrefix(from)
            actions[target] = phase
            persistActionPhase(target, phase)
        }
        drafts.forEach { (key, value) ->
            val target = stateNamespace + messagePrefix(messageId) + key.removePrefix(from)
            states[target] = value
            persistSafeState(target, value)
        }
        removeMessage(DRAFT_MESSAGE_ID)
    }

    /** Drops all state owned by one assistant message (used when it is deleted). */
    @Synchronized
    fun removeMessage(messageId: String) {
        val prefix = stateNamespace + messagePrefix(messageId)
        states.keys.removeAll { it.startsWith(prefix) }
        actions.keys.removeAll { it.startsWith(prefix) }
        preferences?.let { prefs ->
            val editor = prefs.edit()
            prefs.all.keys.filter { it.startsWith(prefix) }.forEach(editor::remove)
            editor.apply()
        }
        _actionVersion.value = _actionVersion.value + 1
    }

    /** Drops all state owned by any of [messageIds] (used when a session is deleted or cleared). */
    @Synchronized
    fun removeMessages(messageIds: Collection<String>) {
        if (messageIds.isEmpty()) return
        val prefixes = messageIds.map { stateNamespace + messagePrefix(it) }
        states.keys.removeAll { key -> prefixes.any { key.startsWith(it) } }
        actions.keys.removeAll { key -> prefixes.any { key.startsWith(it) } }
        preferences?.let { prefs ->
            val editor = prefs.edit()
            prefs.all.keys.filter { key -> prefixes.any(key::startsWith) }.forEach(editor::remove)
            editor.apply()
        }
        _actionVersion.value = _actionVersion.value + 1
    }

    @Synchronized
    fun clear() {
        states.clear()
        actions.clear()
        preferences?.let { prefs ->
            val editor = prefs.edit()
            prefs.all.keys.filter { it.startsWith(stateNamespace) }.forEach(editor::remove)
            editor.apply()
        }
        _actionVersion.value = _actionVersion.value + 1
    }

    @Synchronized
    fun size(): Int = states.size

    private fun State?.orEmptyState(): State = this ?: State()

    private fun State.bounded(): State = copy(
        formValues = formValues.entries
            .take(MAX_FORM_FIELDS)
            .associate { it.key.take(MAX_KEY_CHARS) to it.value.take(MAX_VALUE_CHARS) },
        checkedItems = checkedItems.entries
            .take(MAX_CHECKED_ITEMS)
            .associate { it.key.take(MAX_KEY_CHARS) to it.value },
        ratingValues = ratingValues.entries
            .take(MAX_RATING_VALUES)
            .associate { it.key.take(MAX_KEY_CHARS) to it.value.coerceIn(0, 10) },
        approvalPhases = approvalPhases.entries
            .take(MAX_APPROVALS)
            .associate { it.key.take(MAX_KEY_CHARS) to it.value },
    )

    private fun actionKey(messageId: String?, actionId: String): String =
        stateNamespace + messagePrefix(messageId) + "action:" + actionId

    companion object {
        /** State owner of the answer that is still streaming. */
        const val DRAFT_MESSAGE_ID = "genui-draft"

        /**
         * The single source of state keys. Every stateful block of every message
         * must use it, so two messages that reuse a block id never share state.
         */
        fun key(messageId: String?, blockId: String, schemaVersion: Int = 1): String =
            messagePrefix(messageId) + "schema-v${schemaVersion.coerceAtLeast(1)}:" + blockId

        private fun messagePrefix(messageId: String?): String =
            (messageId?.takeIf { it.isNotBlank() } ?: UNSCOPED) + ":"

        private const val UNSCOPED = "unscoped"
        private const val MAX_KEYS = 256
        private const val MAX_ACTIONS = 128
        private const val MAX_FORM_FIELDS = 32
        private const val MAX_CHECKED_ITEMS = 64
        private const val MAX_RATING_VALUES = 32
        private const val MAX_APPROVALS = 16
        private const val MAX_KEY_CHARS = 96
        private const val MAX_VALUE_CHARS = 500
        private const val PREFERENCES_NAME = "genui_safe_state_v1"
        private const val ENTRY_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        private const val MAX_PERSISTED_KEYS = 256
        private const val MAX_PERSISTED_ACTIONS = 128
        private const val MAX_ITEMS_INDEX = 1_000

    }

    /** Durable allowlist excludes free-form form values, ratings and action payloads. */
    private fun persistSafeState(key: String, state: State) {
        val prefs = preferences ?: return
        val safe = JSONObject().put("savedAt", System.currentTimeMillis())
        val checked = JSONObject()
        state.checkedItems.entries.take(MAX_CHECKED_ITEMS).forEach { (id, value) ->
            if (id.length <= MAX_KEY_CHARS) checked.put(id, value)
        }
        safe.put("checkedItems", checked)
        safe.put("selectedIndex", state.selectedIndex.coerceIn(-1, MAX_ITEMS_INDEX))
        val now = System.currentTimeMillis()
        val editor = prefs.edit().putString(key, safe.toString())
        // Keep the newest entries by their saved time. SharedPreferences keys come back in hash
        // order, so "the last N keys" is an arbitrary subset, not the most recent one.
        val stored = prefs.all.keys
            .filter { it.startsWith(stateNamespace) && ":action:" !in it && it != key }
            .map { persistedKey ->
                persistedKey to runCatching {
                    JSONObject(prefs.getString(persistedKey, null).orEmpty()).optLong("savedAt", 0L)
                }.getOrDefault(0L)
            }
        val (live, expired) = stored.partition { (_, savedAt) -> savedAt > 0L && now - savedAt <= ENTRY_TTL_MS }
        expired.forEach { (persistedKey, _) -> editor.remove(persistedKey) }
        live.sortedByDescending { it.second }
            .drop(MAX_PERSISTED_KEYS - 1)
            .forEach { (persistedKey, _) -> editor.remove(persistedKey) }
        editor.apply()
    }

    /** Only the bounded lifecycle phase is durable; action payloads never enter preferences. */
    private fun persistActionPhase(key: String, phase: ActionPhase) {
        val prefs = preferences ?: return
        val editor = prefs.edit().putString(key, phase.name)
        val actionKeys = prefs.all.keys.filter { it.startsWith(stateNamespace) && ":action:" in it && it != key }
        val retained = actionKeys.takeLast((MAX_PERSISTED_ACTIONS - 1).coerceAtLeast(0)).toSet()
        actionKeys.filter { it !in retained }.forEach(editor::remove)
        editor.apply()
    }

    private fun restoreActionPhase(messageId: String?, actionId: String): ActionPhase? {
        val key = actionKey(messageId, actionId)
        val raw = preferences?.getString(key, null) ?: return null
        return runCatching { ActionPhase.valueOf(raw) }.getOrNull()
            ?: run {
                preferences?.edit()?.remove(key)?.apply()
                null
            }
    }

    private fun restoreSafeState(key: String): State? {
        val prefs = preferences ?: return null
        val raw = prefs.getString(key, null) ?: return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: run {
            prefs.edit().remove(key).apply()
            return null
        }
        val savedAt = json.optLong("savedAt", 0L)
        if (savedAt <= 0L || System.currentTimeMillis() - savedAt > ENTRY_TTL_MS) {
            prefs.edit().remove(key).apply()
            return null
        }
        val checkedJson = json.optJSONObject("checkedItems") ?: JSONObject()
        val checked = buildMap {
            val keys = checkedJson.keys()
            while (keys.hasNext() && size < MAX_CHECKED_ITEMS) {
                val id = keys.next()
                if (id.length <= MAX_KEY_CHARS && checkedJson.opt(id) is Boolean) put(id, checkedJson.getBoolean(id))
            }
        }
        return State(
            selectedIndex = json.optInt("selectedIndex", -1).coerceIn(-1, MAX_ITEMS_INDEX),
            checkedItems = checked,
        )
    }
}
