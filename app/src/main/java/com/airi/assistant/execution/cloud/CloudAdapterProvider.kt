package com.airi.assistant.execution.cloud

import android.content.Context
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.ExecutionRequest

/** Adapter construction boundary for deterministic provider/fault tests. */
fun interface CloudAdapterProvider {
    fun create(
        provider: CloudProvider,
        context: Context,
        request: ExecutionRequest?,
        transport: CloudHttpTransport,
    ): CloudProviderAdapter

    fun create(provider: CloudProvider, context: Context): CloudProviderAdapter =
        create(provider, context, null, DefaultCloudHttpTransport)

    fun create(provider: CloudProvider, context: Context, request: ExecutionRequest?): CloudProviderAdapter =
        create(provider, context, request, DefaultCloudHttpTransport)

    fun create(provider: CloudProvider, context: Context, transport: CloudHttpTransport): CloudProviderAdapter =
        create(provider, context, null, transport)
}

object DefaultCloudAdapterProvider : CloudAdapterProvider {
    override fun create(
        provider: CloudProvider,
        context: Context,
        request: ExecutionRequest?,
        transport: CloudHttpTransport,
    ): CloudProviderAdapter = CloudAdapterFactory.create(provider, context, request, transport)
}
