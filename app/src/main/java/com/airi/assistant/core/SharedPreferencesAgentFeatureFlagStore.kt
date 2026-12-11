package com.airi.assistant.core

import android.content.Context
import android.content.SharedPreferences

/**
 * Android adapter for [AgentFeatureFlagStore]. It stores `flag key -> boolean` and nothing else:
 * no task, user, project or prompt data ever reaches this file.
 */
class SharedPreferencesAgentFeatureFlagStore(
    private val prefs: SharedPreferences,
) : AgentFeatureFlagStore {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    override fun read(key: String): Boolean? = try {
        if (prefs.contains(key)) prefs.getBoolean(key, false) else null
    } catch (_: ClassCastException) {
        // A corrupt entry must behave like "never set", i.e. the documented default.
        null
    }

    override fun write(key: String, enabled: Boolean) {
        prefs.edit().putBoolean(key, enabled).apply()
    }

    override fun clear(key: String) {
        prefs.edit().remove(key).apply()
    }

    companion object {
        const val PREFS_NAME = "airi_agent_feature_flags"
    }
}
