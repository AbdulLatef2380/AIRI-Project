package com.airi.assistant.execution.router

import com.airi.assistant.ai.QueryType
import com.airi.assistant.core.debug.ThermalLevel
import com.airi.assistant.execution.CapabilityProfile
import com.airi.assistant.execution.CompletionMetadata
import com.airi.assistant.execution.ExecOrigin
import com.airi.assistant.execution.ExecutionMode
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.ExecutionResult
import com.airi.assistant.execution.PrivacyLevel
import com.airi.assistant.execution.backend.RuntimeBackend
import org.junit.Assert.assertEquals
import org.junit.Test

class RoutingPolicyTest {

    @Test
    fun localOnlyAlwaysSelectsLocal() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(prompt = "hello"),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.LOCAL_ONLY),
            local = local,
            cloud = cloud
        )

        assertEquals(listOf(local), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.HARD_LOCAL_GATE, selection.reason)
    }

    @Test
    fun requestPrivacyBoundaryBlocksCloudEvenInHybrid() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(prompt = "private", allowCloud = false),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.HYBRID),
            local = local,
            cloud = cloud
        )

        assertEquals(listOf(local), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.HARD_LOCAL_GATE, selection.reason)
    }

    @Test
    fun cloudOnlyOnlineSelectsCloudThenLocalFallback() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(prompt = "hello"),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.CLOUD_ONLY, offlineFallback = true),
            local = local,
            cloud = cloud
        )

        assertEquals(listOf(cloud, local), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.CLOUD_ONLY_ONLINE, selection.reason)
    }

    @Test
    fun cloudOnlyOfflineWithFallbackSelectsLocalWithoutAttemptingCloud() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(prompt = "hello"),
            signals = signals(online = false),
            prefs = prefs(mode = ExecutionMode.CLOUD_ONLY, offlineFallback = true),
            local = local,
            cloud = cloud
        )

        assertEquals(listOf(local), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.CLOUD_ONLY_OFFLINE_FALLBACK, selection.reason)
    }

    @Test
    fun cloudOnlyOfflineWithoutFallbackKeepsCloudSelectionForExplicitErrorHandling() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(prompt = "hello"),
            signals = signals(online = false),
            prefs = prefs(mode = ExecutionMode.CLOUD_ONLY, offlineFallback = false),
            local = local,
            cloud = cloud
        )

        assertEquals(listOf(cloud), selection.backends)
        assertEquals("CLOUD_ONLY mode — offline, no fallback", selection.rationale)
        assertEquals(RoutingPolicy.DecisionReason.CLOUD_ONLY_UNAVAILABLE, selection.reason)
    }

    @Test
    fun hybridAnalyticalRequestPrefersCloudWhenOnline() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(
                prompt = "Explain the trade-offs in detail",
                queryType = QueryType.ANALYTICAL,
                estimatedPromptTokens = 300
            ),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.HYBRID),
            local = local,
            cloud = cloud
        )

        assertEquals(listOf(cloud, local), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.CLOUD_PREFERRED, selection.reason)
    }

    @Test
    fun explicitCloudProviderIsPrimaryEvenForSimpleHybridPrompt() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(
                prompt = "hello",
                requestedProviderId = "openai",
                requestedModelId = "gpt-selected"
            ),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.HYBRID),
            local = local,
            cloud = cloud
        )

        assertEquals(listOf(cloud, local), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.EXPLICIT_CLOUD_TARGET, selection.reason)
    }

    @Test
    fun explicitCloudProviderIsNotSilentlyReplacedByLocalWhenInternetPermissionIsMissing() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(
                prompt = "hello",
                requestedProviderId = "anthropic",
                requestedModelId = "claude-selected"
            ),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.HYBRID, internetPermission = false),
            local = local,
            cloud = cloud
        )

        assertEquals(listOf(cloud), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.EXPLICIT_CLOUD_TARGET, selection.reason)
    }

    @Test
    fun hybridOfflineSelectsOnlyLocal() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(prompt = "hello"),
            signals = signals(online = false),
            prefs = prefs(mode = ExecutionMode.HYBRID),
            local = local,
            cloud = cloud
        )

        assertEquals(listOf(local), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.NETWORK_UNAVAILABLE, selection.reason)
    }

    @Test
    fun visionRequestUsesCloudWhenLocalCannotSupportVision() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(prompt = "describe image", requiresVision = true),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.HYBRID),
            local = local,
            cloud = cloud
        )

        assertEquals(listOf(cloud, local), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.LOCAL_CAPABILITY_MISMATCH, selection.reason)
    }

    @Test
    fun cloudBudgetRoutesNonExplicitRequestToLocal() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(prompt = "large request", estimatedPromptTokens = 900),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.HYBRID, cloudBudgetExhausted = false, maxCloudTokens = 1_000, usedCloudTokens = 500),
            local = local,
            cloud = cloud,
        )

        assertEquals(listOf(local), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.CLOUD_BUDGET_EXHAUSTED, selection.reason)
    }

    @Test
    fun unresolvedExternalOperationPinsTheAdmittedBackend() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(
                prompt = "continue safely",
                externalOperationInFlight = true,
                activeBackendId = "cloud",
            ),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.HYBRID),
            local = local,
            cloud = cloud,
        )

        assertEquals(listOf(cloud), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.EXTERNAL_OPERATION_IN_FLIGHT, selection.reason)
    }

    @Test
    fun explicitNoFallbackNeverTriesSecondBackend() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(prompt = "one backend only", allowBackendFallback = false),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.CLOUD_ONLY, offlineFallback = true),
            local = local,
            cloud = cloud,
        )

        assertEquals(listOf(cloud), selection.backends)
    }

    @Test
    fun hybridDefaultKeepsLocalPrimaryAndCloudFallbackInOrder() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(prompt = "simple request"),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.HYBRID),
            local = local,
            cloud = cloud,
        )

        assertEquals(listOf(local, cloud), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.HYBRID_LOCAL_DEFAULT, selection.reason)
    }

    @Test
    fun cloudPrimaryKeepsLocalFallbackForTransientBackendFailure() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(prompt = "cloud-only request"),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.CLOUD_ONLY, offlineFallback = true),
            local = local,
            cloud = cloud,
        )

        assertEquals(listOf(cloud, local), selection.backends)
        assertEquals(RoutingPolicy.DecisionReason.CLOUD_ONLY_ONLINE, selection.reason)
    }

    @Test
    fun unavailableFallbackIsOmittedRatherThanRetried() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = false, CapabilityProfile.CLOUD_STREAMING)

        val selection = RoutingPolicy.select(
            request = ExecutionRequest(prompt = "simple request"),
            signals = signals(online = true),
            prefs = prefs(mode = ExecutionMode.HYBRID),
            local = local,
            cloud = cloud,
        )

        assertEquals(listOf(local), selection.backends)
    }

    @Test
    fun localPrimaryStaysOnDeviceOnlineAndOffline() {
        val local = backend("local", ExecOrigin.LOCAL, available = true, CapabilityProfile.LOCAL_CPU)
        val cloud = backend("cloud", ExecOrigin.CLOUD, available = true, CapabilityProfile.CLOUD_STREAMING)

        for (online in listOf(true, false)) {
            val selection = RoutingPolicy.select(
                request = ExecutionRequest(prompt = "x".repeat(2_000)),
                signals = signals(online),
                prefs = prefs(mode = ExecutionMode.HYBRID).copy(localPrimary = true),
                local = local,
                cloud = cloud,
            )
            assertEquals(listOf(local), selection.backends)
        }
    }

    private fun prefs(
        mode: ExecutionMode,
        offlineFallback: Boolean = true,
        internetPermission: Boolean = true,
        cloudBudgetExhausted: Boolean = false,
        maxCloudTokens: Int = 50_000,
        usedCloudTokens: Int = 0,
    ) = FakeRoutingPreferences(
        effectiveMode = mode,
        privacyLevel = PrivacyLevel.BALANCED,
        internetPermissionGranted = internetPermission,
        offlineFallbackEnabled = offlineFallback,
        isCloudBudgetExhausted = cloudBudgetExhausted,
        maxDailyCloudTokens = maxCloudTokens,
        cloudTokensUsedToday = usedCloudTokens,
    )

    private fun signals(online: Boolean) = DeviceSignals(
        thermalLevel = ThermalLevel.NONE,
        thermalRaw = 0,
        availRamMb = 2_048,
        totalRamMb = 4_096,
        isLowMemory = false,
        networkAvailable = online,
        networkType = if (online) DeviceSignals.NetworkType.WIFI else DeviceSignals.NetworkType.NONE,
        batteryLevel = 100,
        isCharging = true,
        cpuCores = 4
    )

    private fun backend(
        id: String,
        origin: ExecOrigin,
        available: Boolean,
        capabilities: CapabilityProfile
    ) = FakeBackend(id, origin, available, capabilities)

    private data class FakeRoutingPreferences(
        override val effectiveMode: ExecutionMode,
        override val privacyLevel: PrivacyLevel,
        override val internetPermissionGranted: Boolean,
        override val offlineFallbackEnabled: Boolean,
        override val isCloudBudgetExhausted: Boolean = false,
        override val maxDailyCloudTokens: Int = 50_000,
        override val cloudTokensUsedToday: Int = 0,
        override val localPrimary: Boolean = false
    ) : RoutingPreferences

    private data class FakeBackend(
        override val id: String,
        override val origin: ExecOrigin,
        override val isAvailable: Boolean,
        override val capabilities: CapabilityProfile
    ) : RuntimeBackend {
        override val displayName: String = id

        override suspend fun generateStream(
            request: ExecutionRequest,
            onToken: suspend (String) -> Unit,
            onComplete: suspend (String, Long, CompletionMetadata) -> Unit,
            onError: suspend (String) -> Unit
        ) = error("Not used by RoutingPolicyTest")

        override suspend fun generate(request: ExecutionRequest): ExecutionResult =
            error("Not used by RoutingPolicyTest")
    }
}
