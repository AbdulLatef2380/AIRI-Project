package com.airi.assistant.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.airi.assistant.connector.ConnectorAccessProfile
import com.airi.assistant.connector.ConnectorAvailability
import com.airi.assistant.connector.ConnectorMeta
import com.airi.assistant.connector.ConnectorReadiness
import com.airi.assistant.connector.ConnectorState
import com.airi.assistant.connector.ConnectorType
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.integrations.google.GoogleDataScopes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** ViewModel for the connector catalog, lifecycle controls, and user access grants. */
class ConnectorsViewModel(application: Application) : AndroidViewModel(application) {

    private val registry = ServiceLocator.connectorRegistry
    private val accessProfileStore = ServiceLocator.connectorAccessProfileStore

    private val _selectedTab = MutableStateFlow(ConnectorType.API)
    val selectedTab: StateFlow<ConnectorType> = _selectedTab.asStateFlow()

    private val _items = MutableStateFlow<List<ConnectorRow>>(emptyList())
    val items: StateFlow<List<ConnectorRow>> = _items.asStateFlow()

    private val _accessProfiles = MutableStateFlow<Map<String, ConnectorAccessProfile>>(emptyMap())
    val accessProfiles: StateFlow<Map<String, ConnectorAccessProfile>> = _accessProfiles.asStateFlow()

    init {
        viewModelScope.launch {
            registry.meta.collectLatest {
                val metas = registry.catalogMeta()
                refreshAccessProfiles(metas.map { it.id })
                observeItems(metas).collect { rows -> _items.value = rows }
            }
        }
    }

    fun selectTab(type: ConnectorType) {
        _selectedTab.value = type
    }

    fun connect(id: String) {
        val meta = registry.catalogMeta().firstOrNull { it.id == id } ?: return
        if (meta.runtimeId == id && registry.get(id) == null) return
        if (meta.availability == ConnectorAvailability.COMING_SOON) return
        // P1-14: ConnectorAuthorizationManager is the single owner of every provider
        // authorization. This ViewModel only wires up local/no-account connectors and must
        // never start a provider connection on its own.
        if (com.airi.assistant.connector.ConnectorAuthStrategies.forMeta(meta).officialAuthorizationRequired) return
        viewModelScope.launch { registry.connect(meta.runtimeId, persistConnection = true) }
    }

    fun disconnect(id: String) {
        val meta = registry.catalogMeta().firstOrNull { it.id == id }
        val runtimeId = meta?.runtimeId ?: id
        if (registry.get(runtimeId) == null) return
        viewModelScope.launch { ServiceLocator.connectorAuthorizationManager.disconnect(meta?.id ?: id) }
    }

    fun selectableAccessProfiles(surfaceId: String): List<ConnectorAccessProfile> {
        val meta = registry.catalogMeta().firstOrNull { it.id == surfaceId }
            ?: return listOf(ConnectorAccessProfile.NOT_CONFIGURED)
        val permissions = registry.get(meta.runtimeId)?.agentActions().orEmpty()
            .filter { (it.surfaceId ?: meta.runtimeId) == surfaceId }
            .map { it.permission }
            .toSet()
            .ifEmpty { com.airi.assistant.connector.mcp.remote.McpServerSpecs.permissionsBeforeSignIn(meta.runtimeId) }
        return ConnectorAccessProfile.selectableFor(permissions)
    }

    fun deleteAvailable(surfaceId: String): Boolean {
        val meta = registry.catalogMeta().firstOrNull { it.id == surfaceId } ?: return false
        return registry.get(meta.runtimeId)?.agentActions().orEmpty()
            .any { (it.surfaceId ?: meta.runtimeId) == surfaceId && it.permission == com.airi.assistant.connector.ConnectorPermissionLevel.DESTRUCTIVE }
    }

    fun deleteGranted(surfaceId: String): Boolean = accessProfileStore.deleteGranted(surfaceId)

    fun setDeleteGranted(surfaceId: String, granted: Boolean) {
        if (_items.value.none { it.meta.id == surfaceId }) return
        accessProfileStore.setDeleteGranted(surfaceId, granted)
    }

    /**
     * Records the user's access ceiling. Choosing an access level is separate from
     * connection state: it never disconnects a healthy connector. A level that needs
     * scopes the current grant lacks is enforced at execution time (the action is
     * refused with an authorization-required result) and is upgraded through an
     * explicit re-authorization, which keeps the existing connection until it succeeds.
     */
    fun setAccessProfile(surfaceId: String, profile: ConnectorAccessProfile) {
        if (_items.value.none { it.meta.id == surfaceId }) return
        accessProfileStore.set(surfaceId, profile)
        _accessProfiles.value = _accessProfiles.value.toMutableMap().apply {
            if (profile == ConnectorAccessProfile.NOT_CONFIGURED) remove(surfaceId)
            else put(surfaceId, profile)
        }
    }

    /**
     * True when the connector is connected but its provider grant is narrower than the
     * selected access profile. The UI offers "continue setup" (re-authorization) and the
     * existing connection stays intact until the new consent succeeds.
     */
    fun needsReauthorization(surfaceId: String): Boolean =
        runCatching { ServiceLocator.connectorAuthorizationManager.needsReauthorization(surfaceId) }.getOrDefault(false)

    /** ON_RESUME hook: re-reads user grants after returning from a browser or consent screen. */
    fun onResume() {
        refreshAccessProfiles(registry.catalogMeta().map { it.id })
    }

    private fun refreshAccessProfiles(surfaceIds: List<String>) {
        _accessProfiles.value = surfaceIds.distinct().mapNotNull { surfaceId ->
            accessProfileStore.get(surfaceId)
                .takeIf { it != ConnectorAccessProfile.NOT_CONFIGURED }
                ?.let { surfaceId to it }
        }.toMap()
    }

    private fun observeItems(metas: List<ConnectorMeta>): Flow<List<ConnectorRow>> {
        if (metas.isEmpty()) return flowOf(emptyList())
        val stateFlows = metas.map { meta ->
            if (meta.runtimeId == "google" && meta.id in GoogleDataScopes.surfaceIds) {
                ServiceLocator.googleAuthService.stateForSurface(meta.id)
            } else {
                registry.get(meta.runtimeId)?.state() ?: flowOf(
                    ConnectorState(
                        connected = false,
                        healthy = false,
                        statusLine = if (meta.availability == ConnectorAvailability.COMING_SOON) {
                            "Connector adapter is not available"
                        } else {
                            "Connector is not registered"
                        },
                        readiness = if (meta.availability == ConnectorAvailability.COMING_SOON) {
                            ConnectorReadiness.UNSUPPORTED
                        } else {
                            ConnectorReadiness.NOT_REGISTERED
                        },
                        readinessReason = if (meta.availability == ConnectorAvailability.COMING_SOON) {
                            "The runtime adapter is not available in this release."
                        } else {
                            "The catalog entry has no registered runtime adapter."
                        },
                    )
                )
            }
        }
        return combine(stateFlows) { states ->
            metas.mapIndexed { index, meta -> ConnectorRow(meta = meta, state = states[index]) }
        }
    }

    data class ConnectorRow(val meta: ConnectorMeta, val state: ConnectorState)
}
