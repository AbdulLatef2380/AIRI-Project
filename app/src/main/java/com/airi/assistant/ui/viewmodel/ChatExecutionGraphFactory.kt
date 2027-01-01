package com.airi.assistant.ui.viewmodel

import android.content.Context
import com.airi.assistant.agent.loop.tool.ToolDispatcher
import com.airi.assistant.ai.LlamaManager
import com.airi.assistant.ai.skills.SkillApprovalGate
import com.airi.assistant.ai.skills.SkillContext
import com.airi.assistant.ai.skills.SkillModelBridge
import com.airi.assistant.ai.skills.SkillRoutingRegistry
import com.airi.assistant.ai.skills.SkillToolBridge
import com.airi.assistant.connector.ConnectorAccessProfileStore
import com.airi.assistant.connector.ConnectorRegistry
import com.airi.assistant.connector.ConnectorRuntimeManager
import com.airi.assistant.connector.ConnectorToolBridge
import com.airi.assistant.execution.HybridOrchestrator
import com.airi.assistant.execution.accounting.TokenAccountant
import com.airi.assistant.execution.prefs.AttachmentCloudConsentPreferences
import com.airi.assistant.execution.backend.CloudBackend
import com.airi.assistant.execution.backend.LocalLlamaBackend
import com.airi.assistant.execution.prefs.ExecModePreferences
import com.airi.assistant.execution.router.RuntimeRouter
import com.airi.assistant.memory.repository.MemoryManager
import com.airi.assistant.security.ExecutionFirewall
import com.airi.assistant.telemetry.PrivacyTelemetryReporter
import com.airi.assistant.workspace.ArtifactManager
import com.airi.assistant.device.runtime.DeviceActionRuntime

/**
 * Explicit composition root for the chat execution path. Backend selection,
 * runtime routing, skill/connector bridges, and the shared tool-admission gate
 * are assembled here rather than spread through the 8k-line ViewModel.
 */
internal object ChatExecutionGraphFactory {
    data class Graph(
        val localBackend: LocalLlamaBackend,
        val cloudBackend: CloudBackend,
        val runtimeRouter: RuntimeRouter,
        val hybridOrchestrator: HybridOrchestrator,
    )

    data class ToolRuntimeGraph(
        val skillToolBridge: SkillToolBridge,
        val connectorToolBridge: ConnectorToolBridge,
        val toolDispatcher: ToolDispatcher,
    )

    fun create(
        context: Context,
        llamaManager: LlamaManager,
        tokenAccountant: TokenAccountant,
        execModePreferences: ExecModePreferences,
        privacyTelemetryReporter: PrivacyTelemetryReporter,
    ): Graph {
        val local = LocalLlamaBackend(llamaManager)
        val cloud = CloudBackend(
            prefs = execModePreferences,
            context = context.applicationContext,
            tokenAccountant = tokenAccountant,
            telemetry = privacyTelemetryReporter,
        )
        val router = RuntimeRouter(local, cloud, execModePreferences)
        return Graph(
            localBackend = local,
            cloudBackend = cloud,
            runtimeRouter = router,
            hybridOrchestrator = HybridOrchestrator(router, execModePreferences) {
                AttachmentCloudConsentPreferences(context).termsAccepted()
            },
        )
    }

    fun createToolRuntime(
        context: Context,
        skillRegistry: SkillRoutingRegistry,
        skillModelBridge: SkillModelBridge?,
        skillContextProvider: () -> SkillContext,
        connectorHealthProvider: (String) -> Boolean,
        readinessContextProvider: () -> SkillContext,
        skillApprovalGate: SkillApprovalGate,
        connectorRegistry: ConnectorRegistry,
        connectorRuntimeManager: ConnectorRuntimeManager,
        connectorAccessProfiles: ConnectorAccessProfileStore,
        memoryManager: MemoryManager?,
        sessionIdProvider: () -> String,
        braveApiKeyProvider: () -> String?,
        artifactManager: ArtifactManager,
        executionFirewall: ExecutionFirewall,
        deviceActionRuntime: DeviceActionRuntime,
    ): ToolRuntimeGraph {
        val skillBridge = SkillToolBridge(
            registry = skillRegistry,
            context = context.applicationContext,
            modelBridge = skillModelBridge,
            skillCtx = skillContextProvider,
            isConnectorHealthy = connectorHealthProvider,
            readinessCtx = readinessContextProvider,
            approvalGate = skillApprovalGate,
        )
        val connectorBridge = ConnectorToolBridge(
            registry = connectorRegistry,
            runtime = connectorRuntimeManager,
            accessProfiles = connectorAccessProfiles,
        )
        val dispatcher = ToolDispatcher(
            memoryManager = memoryManager,
            sessionIdProvider = sessionIdProvider,
            braveApiKeyProvider = braveApiKeyProvider,
            skillToolBridge = skillBridge,
            connectorToolBridge = connectorBridge,
            artifactManager = artifactManager,
            deviceActionRuntime = deviceActionRuntime,
            executionFirewall = executionFirewall,
        )
        return ToolRuntimeGraph(skillBridge, connectorBridge, dispatcher)
    }
}
