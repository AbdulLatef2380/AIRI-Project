package com.airi.assistant.connector.oauth.broker

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists only server-issued project identifiers and their explicit local mapping.
 * A local WorkspaceSession id is never returned as a server project id.
 */
class ServerProjectIdentityStore(context: Context) : ServerProjectIdProvider {
    private val preferences: SharedPreferences = context.applicationContext.getSharedPreferences(
        "server_project_identity", Context.MODE_PRIVATE,
    )

    override fun currentServerProjectId(): String? = synchronized(this) {
        preferences.getString(KEY_CURRENT_SERVER_PROJECT, null)?.takeIf(::isSafeId)
    }

    fun serverProjectForLocalWorkspace(localWorkspaceId: String): String? = synchronized(this) {
        if (!isSafeId(localWorkspaceId)) return@synchronized null
        preferences.getString(mappingKey(localWorkspaceId), null)?.takeIf(::isSafeId)
    }

    /** Stores a server-issued id only after the caller has received it from a trusted callable. */
    fun bind(localWorkspaceId: String, serverProjectId: String): Boolean = synchronized(this) {
        if (!isSafeId(localWorkspaceId) || !isSafeId(serverProjectId)) return@synchronized false
        preferences.edit()
            .putString(mappingKey(localWorkspaceId), serverProjectId)
            .putString(KEY_CURRENT_LOCAL_WORKSPACE, localWorkspaceId)
            .putString(KEY_CURRENT_SERVER_PROJECT, serverProjectId)
            .commit()
    }

    fun selectLocalWorkspace(localWorkspaceId: String): Boolean = synchronized(this) {
        val serverProject = serverProjectForLocalWorkspace(localWorkspaceId) ?: return@synchronized false
        preferences.edit()
            .putString(KEY_CURRENT_LOCAL_WORKSPACE, localWorkspaceId)
            .putString(KEY_CURRENT_SERVER_PROJECT, serverProject)
            .commit()
    }

    fun clearCurrent() = synchronized(this) {
        preferences.edit().remove(KEY_CURRENT_LOCAL_WORKSPACE).remove(KEY_CURRENT_SERVER_PROJECT).commit()
    }

    private fun mappingKey(localWorkspaceId: String) = "mapping:$localWorkspaceId"

    private companion object {
        const val KEY_CURRENT_LOCAL_WORKSPACE = "currentLocalWorkspaceId"
        const val KEY_CURRENT_SERVER_PROJECT = "currentServerProjectId"
        val SAFE_ID = Regex("^[A-Za-z0-9._~-]{1,128}$")
        fun isSafeId(value: String): Boolean = SAFE_ID.matches(value)
    }
}
