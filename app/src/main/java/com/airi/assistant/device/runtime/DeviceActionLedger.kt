package com.airi.assistant.device.runtime

import android.content.Context

interface DeviceActionLedger {
    enum class State { IN_FLIGHT, COMPLETED }
    fun state(idempotencyKey: String): State?
    fun reserve(idempotencyKey: String): Boolean
    fun record(idempotencyKey: String, state: State)
    fun release(idempotencyKey: String)
}

class InMemoryDeviceActionLedger : DeviceActionLedger {
    private val states = LinkedHashMap<String, DeviceActionLedger.State>()
    @Synchronized override fun state(idempotencyKey: String) = states[idempotencyKey]
    @Synchronized override fun reserve(idempotencyKey: String): Boolean {
        if (states.containsKey(idempotencyKey)) return false
        states[idempotencyKey] = DeviceActionLedger.State.IN_FLIGHT
        return true
    }
    @Synchronized override fun record(idempotencyKey: String, state: DeviceActionLedger.State) { states[idempotencyKey] = state }
    @Synchronized override fun release(idempotencyKey: String) { states.remove(idempotencyKey) }
}

/** Persists only opaque idempotency state; action arguments and targets never enter preferences. */
class SharedPreferencesDeviceActionLedger(context: Context) : DeviceActionLedger {
    private val prefs = context.applicationContext.getSharedPreferences("airi_device_action_ledger", Context.MODE_PRIVATE)
    private val lock = Any()
    override fun state(idempotencyKey: String): DeviceActionLedger.State? = synchronized(lock) {
        prefs.getString(key(idempotencyKey), null)?.let { runCatching { DeviceActionLedger.State.valueOf(it) }.getOrNull() }
    }
    override fun reserve(idempotencyKey: String): Boolean = synchronized(lock) {
        if (prefs.contains(key(idempotencyKey))) return false
        prefs.edit().putString(key(idempotencyKey), DeviceActionLedger.State.IN_FLIGHT.name).commit()
    }
    override fun record(idempotencyKey: String, state: DeviceActionLedger.State) {
        synchronized(lock) { prefs.edit().putString(key(idempotencyKey), state.name).commit() }
    }
    override fun release(idempotencyKey: String) {
        synchronized(lock) { prefs.edit().remove(key(idempotencyKey)).commit() }
    }
    private fun key(id: String) = "k_${DeviceActionHash.sha256(id)}"
}
