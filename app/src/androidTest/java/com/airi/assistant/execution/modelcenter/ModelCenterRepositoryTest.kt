package com.airi.assistant.execution.modelcenter

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.security.SecureApiKeyStore
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ModelCenterRepositoryTest {
    @Test
    fun failedRefreshRetainsCatalogSelectionAndKeepsCredentialOutsideMetadata() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val metadataPrefs = context.getSharedPreferences("airi_model_center_v1", Context.MODE_PRIVATE)
        val originalMetadata = metadataPrefs.all.toMap()
        metadataPrefs.edit().clear().commit()
        val keyStore = SecureApiKeyStore(context)
        val oldKey = keyStore.getKey(CloudProvider.OPENAI)
        val testKey = "model-center-test-key-not-for-metadata"
        var shouldFail = false
        val model = ProviderModelDescriptor(
            identity = "openai:gpt-contract-test",
            providerId = "openai",
            provider = CloudProvider.OPENAI,
            modelId = "gpt-contract-test",
            displayName = "Contract test model",
            capabilities = setOf(ModelCapability.CHAT, ModelCapability.TOOLS),
            verifiedCapabilities = setOf(ModelCapability.CHAT, ModelCapability.TOOLS),
            pricing = ModelPricing(
                status = PriceStatus.FREE,
                inputPerMillionUsd = 0.0,
                outputPerMillionUsd = 0.0,
                sourceUrl = "https://example.test/pricing",
            ),
            lifecycle = ModelLifecycle.ACTIVE,
            availability = ModelAvailability.AVAILABLE,
            discoveredAt = 1L,
            source = CatalogSource.PROVIDER_API,
        )
        val factory = ProviderModelDiscoveryFactory { id, _ ->
            object : ProviderModelDiscovery {
                override val providerId = id
                override val provider = CloudProvider.OPENAI
                override suspend fun discover(connection: ProviderConnection, apiKey: String): DiscoveryResult {
                    assertEquals(testKey, apiKey)
                    return if (shouldFail) {
                        DiscoveryResult.Failure(
                            connection.copy(status = ConnectionStatus.DEGRADED),
                            DiscoveryFailure(DiscoveryFailureKind.NETWORK, safeMessage = "simulated outage"),
                        )
                    } else {
                        DiscoveryResult.Success(listOf(model), connection.copy(status = ConnectionStatus.VALID))
                    }
                }
            }
        }
        val startupDispatcher = StandardTestDispatcher()
        val startupScope = CoroutineScope(SupervisorJob() + startupDispatcher)

        try {
            keyStore.saveKey(CloudProvider.OPENAI, testKey)
            val repository = ModelCenterRepository(context, factory, startupScope, startupDispatcher)
            assertEquals(InitializationState.Loading, repository.state.value.initialization)
            val selectionBeforeReady = ModelSelection(ModelSelectionMode.AUTO, strictFree = true)
            repository.select(selectionBeforeReady)
            assertEquals(selectionBeforeReady, repository.selection())
            startupDispatcher.scheduler.advanceUntilIdle()
            assertEquals(InitializationState.Ready, repository.state.value.initialization)
            assertEquals(selectionBeforeReady, repository.selection())
            val firstRefresh = repository.refresh("openai", force = true)
            assertTrue(firstRefresh is DiscoveryResult.Success)
            repository.select(
                ModelSelection(
                    mode = ModelSelectionMode.MANUAL,
                    providerId = "openai",
                    modelId = "gpt-contract-test",
                    strictFree = true,
                    maxInputPerMillionUsd = 0.0,
                    maxOutputPerMillionUsd = 0.0,
                ),
            )

            shouldFail = true
            val failedRefresh = repository.refresh("openai", force = true)
            assertTrue(failedRefresh is DiscoveryResult.Failure)
            assertEquals(listOf("gpt-contract-test"), repository.models("openai").map { it.modelId })

            val restored = ModelCenterRepository(context, factory)
            assertTrue(restored.awaitReady())
            assertEquals(listOf(model), restored.models("openai"))
            assertEquals(repository.selection(), restored.selection())
            assertEquals(ConnectionStatus.DEGRADED, restored.providers().first { it.providerId == "openai" }.status)

            val serializedMetadata = metadataPrefs.all.values.joinToString(separator = "|")
            assertFalse(serializedMetadata.contains(testKey))
            assertTrue(keyStore.getKey(CloudProvider.OPENAI) == testKey)
        } finally {
            startupScope.cancel()
            if (oldKey == null) keyStore.clearKey(CloudProvider.OPENAI)
            else keyStore.saveKey(CloudProvider.OPENAI, oldKey)
            metadataPrefs.edit().clear().apply {
                originalMetadata.forEach { (key, value) ->
                    when (value) {
                        is String -> putString(key, value)
                        is Boolean -> putBoolean(key, value)
                        is Int -> putInt(key, value)
                        is Long -> putLong(key, value)
                        is Float -> putFloat(key, value)
                        is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                    }
                }
            }.commit()
        }
    }
}
