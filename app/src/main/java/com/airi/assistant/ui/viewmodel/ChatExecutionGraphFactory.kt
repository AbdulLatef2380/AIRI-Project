package com.airi.assistant.ui.viewmodel

import android.content.Context
import com.airi.assistant.ai.LlamaManager
import com.airi.assistant.execution.HybridOrchestrator
import com.airi.assistant.execution.accounting.TokenAccountant
import com.airi.assistant.execution.backend.CloudBackend
import com.airi.assistant.execution.backend.LocalLlamaBackend
import com.airi.assistant.execution.prefs.ExecModePreferences
import com.airi.assistant.execution.router.RuntimeRouter
import com.airi.assistant.telemetry.PrivacyTelemetryReporter

/**
 * Explicit composition root for the chat execution path. This keeps backend
 * identity, routing policy, and orchestration ownership together and lets JVM
 * tests assert the graph wiring without constructing the 8k-line ViewModel.
 */
internal object ChatExecutionGraphFactory {
    data class Graph(
        val localBackend: LocalLlamaBackend,
        val cloudBackend: CloudBackend,
        val runtimeRouter: RuntimeRouter,
        val hybridOrchestrator: HybridOrchestrator,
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
            hybridOrchestrator = HybridOrchestrator(router, execModePreferences),
        )
    }
}
