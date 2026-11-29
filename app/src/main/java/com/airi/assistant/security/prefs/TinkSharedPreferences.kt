package com.airi.assistant.security.prefs

import android.content.SharedPreferences

/**
 * SharedPreferences whose keys and values are encrypted by [TinkPrefsCodec] before they reach
 * [backing]. Drop-in for the call sites that used EncryptedSharedPreferences.
 *
 * Failure policy matches the old class: a value that cannot be decrypted behaves as absent
 * (callers fail closed); writes never fall back to plaintext.
 */
class TinkSharedPreferences(
    private val backing: SharedPreferences,
    private val codec: TinkPrefsCodec,
) : SharedPreferences {

    private val listeners = java.util.Collections.synchronizedSet(
        java.util.Collections.newSetFromMap(java.util.WeakHashMap<SharedPreferences.OnSharedPreferenceChangeListener, Boolean>())
    )

    private fun read(key: String): Any? {
        val encKey = codec.encryptKey(key)
        val raw = backing.getString(encKey, null) ?: return null
        return runCatching { codec.decryptValue(encKey, raw) }.getOrNull()
    }

    override fun getAll(): MutableMap<String, *> {
        val out = HashMap<String, Any>()
        for ((encKey, raw) in backing.all) {
            if (raw !is String) continue
            runCatching {
                out[codec.decryptKey(encKey)] = codec.decryptValue(encKey, raw)
            }
        }
        return out
    }

    override fun getString(key: String, defValue: String?): String? =
        when (val v = read(key)) { null -> defValue; is String -> v; else -> throw ClassCastException("$key is not a String") }

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        when (val v = read(key)) { null -> defValues; is Set<*> -> (v as Set<String>).toMutableSet(); else -> throw ClassCastException("$key is not a Set") }

    override fun getInt(key: String, defValue: Int): Int =
        when (val v = read(key)) { null -> defValue; is Int -> v; else -> throw ClassCastException("$key is not an Int") }

    override fun getLong(key: String, defValue: Long): Long =
        when (val v = read(key)) { null -> defValue; is Long -> v; else -> throw ClassCastException("$key is not a Long") }

    override fun getFloat(key: String, defValue: Float): Float =
        when (val v = read(key)) { null -> defValue; is Float -> v; else -> throw ClassCastException("$key is not a Float") }

    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        when (val v = read(key)) { null -> defValue; is Boolean -> v; else -> throw ClassCastException("$key is not a Boolean") }

    override fun contains(key: String): Boolean = backing.contains(codec.encryptKey(key))

    override fun edit(): SharedPreferences.Editor = EditorImpl()

    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) { listeners.add(l) }
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) { listeners.remove(l) }

    private inner class EditorImpl : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>() // null value = remove
        private var clearAll = false

        private fun put(key: String, value: Any?): SharedPreferences.Editor { pending[key] = value; return this }
        override fun putString(key: String, value: String?) = put(key, value)
        override fun putStringSet(key: String, values: MutableSet<String>?) = put(key, values?.toSet())
        override fun putInt(key: String, value: Int) = put(key, value)
        override fun putLong(key: String, value: Long) = put(key, value)
        override fun putFloat(key: String, value: Float) = put(key, value)
        override fun putBoolean(key: String, value: Boolean) = put(key, value)
        override fun remove(key: String) = put(key, null)
        override fun clear(): SharedPreferences.Editor { clearAll = true; pending.clear(); return this }

        override fun commit(): Boolean = runCatching { flush() }.isSuccess
        override fun apply() { runCatching { flush() } }

        private fun flush() {
            val ed = backing.edit()
            if (clearAll) ed.clear()
            for ((key, value) in pending) {
                val encKey = codec.encryptKey(key)
                if (value == null) ed.remove(encKey) else ed.putString(encKey, codec.encryptValue(encKey, value))
            }
            // Encrypt everything first (above) so a crypto failure leaves the backing store untouched.
            check(ed.commit()) { "backing commit failed" }
            val changed = pending.keys.toList()
            synchronized(listeners) { listeners.toList() }.forEach { l -> changed.forEach { l.onSharedPreferenceChanged(this@TinkSharedPreferences, it) } }
        }
    }
}
