package com.airi.assistant.assistant

import android.content.Context
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.ExecutionMode
import com.airi.assistant.execution.cloud.CustomEndpointPin
import com.airi.assistant.execution.cloud.EmbeddedProviderConfig
import com.airi.assistant.ai.remote.RemoteModelRegistry

/**
 * The assistant follows the app's own cloud permission and active model, the same way chat does; it
 * has no switch of its own. Read it for every request, so a change takes effect at once.
 */
object ActiveModelRoute {
    data class Target(val providerId: String = "", val modelId: String = "")

    /** False when the person froze the cloud, revoked internet access or chose maximum privacy. */
    fun cloudAllowed(): Boolean = ServiceLocator.execModePrefs.effectiveMode != ExecutionMode.LOCAL_ONLY

    /** Empty means no cloud model is active, and routing decides by the execution mode. */
    fun target(context: Context): Target {
        if (!cloudAllowed() || ServiceLocator.execModePrefs.localPrimary) return Target()
        val remote = RemoteModelRegistry.getActive()
        val model = remote?.name
            ?: EmbeddedProviderConfig.getActiveProvider(context)?.defaultModel
            ?: return Target()
        val provider = ServiceLocator.execModePrefs.preferredProvider
        if (provider == CloudProvider.CUSTOM) CustomEndpointPin.pin(model, remote?.serverUrl.orEmpty())
        return Target(provider.name.lowercase(), model)
    }
}
