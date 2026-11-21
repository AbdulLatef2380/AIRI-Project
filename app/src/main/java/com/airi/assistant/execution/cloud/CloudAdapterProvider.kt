package com.airi.assistant.execution.cloud

import android.content.Context
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.ExecutionRequest

/** Adapter construction boundary for deterministic provider/fault tests. */
fun interface CloudAdapterProvider {
    fun create(
        provider: CloudProvider,
        context: Context,
        request: ExecutionRequest? = null,
        transport: CloudHttpTransport = DefaultCloudHttpTransport,
    ): CloudProviderAdapter
}

object DefaultCloudAdapterProvider : CloudAdapterProvider {
    override fun create(
        provider: CloudProvider,
        context: Context,
        request: ExecutionRequest?,
        transport: CloudHttpTransport,
    ): CloudProviderAdapter = CloudAdapterFactory.create(provider, context, request, transport)
}
