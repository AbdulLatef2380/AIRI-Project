package com.airi.assistant.execution.modelcenter

import com.airi.assistant.execution.CloudProvider
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelCenterDispatchPolicyTest {
    @Test
    fun `manual dispatch returns only exact selected provider and model`() {
        val requested = model("openai", "gpt-requested", PriceStatus.PAID, setOf(ModelCapability.CHAT, ModelCapability.TOOLS))
        val decision = resolve(
            selection = ModelSelection(ModelSelectionMode.MANUAL, "openai", "gpt-requested"),
            catalog = listOf(requested, model("openai", "other", PriceStatus.FREE)),
            activeProviderId = "openai",
            constraints = ModelSelectionConstraints(requiredCapabilities = setOf(ModelCapability.CHAT, ModelCapability.TOOLS)),
        )
        assertEquals(ModelDispatchDecision.Selected(requested), decision)
    }

    @Test
    fun `manual missing model is rejected and exact provider is selected without legacy fallback`() {
        val catalog = listOf(model("anthropic", "claude", PriceStatus.FREE))
        val missing = resolve(
            ModelSelection(ModelSelectionMode.MANUAL, "openai", "removed-model"), catalog, "openai",
        )
        assertEquals(ModelDispatchDecision.Rejected(ModelDispatchDecision.Rejection.MANUAL_MODEL_MISSING), missing)

        val exactProvider = resolve(
            ModelSelection(ModelSelectionMode.MANUAL, "anthropic", "claude"), catalog, "openai",
        )
        assertEquals(ModelDispatchDecision.Selected(catalog.single()), exactProvider)
    }

    @Test
    fun `manual model is rejected when it cannot satisfy capability or price constraints`() {
        val model = model("openai", "small", PriceStatus.PAID, setOf(ModelCapability.CHAT))
        val capabilityFailure = resolve(
            ModelSelection(ModelSelectionMode.MANUAL, "openai", "small"), listOf(model), "openai",
            constraints = ModelSelectionConstraints(requiredCapabilities = setOf(ModelCapability.CHAT, ModelCapability.TOOLS)),
        )
        assertEquals(ModelDispatchDecision.Rejected(ModelDispatchDecision.Rejection.MODEL_INCOMPATIBLE), capabilityFailure)

        val priceFailure = resolve(
            ModelSelection(ModelSelectionMode.MANUAL, "openai", "small", maxInputPerMillionUsd = 0.2),
            listOf(model.copy(pricing = ModelPricing(PriceStatus.PAID, 0.5, 0.7))), "openai",
        )
        assertEquals(ModelDispatchDecision.Rejected(ModelDispatchDecision.Rejection.MODEL_INCOMPATIBLE), priceFailure)
    }

    @Test
    fun `dispatch rejects capabilities inferred from a model name but not verified by provider metadata`() {
        val model = model("openai", "gpt-tools-looking-name", PriceStatus.PAID,
            setOf(ModelCapability.CHAT, ModelCapability.TOOLS)).copy(verifiedCapabilities = setOf(ModelCapability.CHAT))
        val decision = resolve(
            selection = ModelSelection(ModelSelectionMode.MANUAL, "openai", "gpt-tools-looking-name"),
            catalog = listOf(model),
            activeProviderId = "openai",
            constraints = ModelSelectionConstraints(
                requiredCapabilities = setOf(ModelCapability.CHAT, ModelCapability.TOOLS),
                requireVerifiedCapabilities = true,
            ),
        )
        assertEquals(ModelDispatchDecision.Rejected(ModelDispatchDecision.Rejection.MODEL_INCOMPATIBLE), decision)
    }

    @Test
    fun `auto selects eligible model only from active provider using free and capability constraints`() {
        val wrongProvider = model("anthropic", "free-tools", PriceStatus.FREE, setOf(ModelCapability.CHAT, ModelCapability.TOOLS))
        val paidActive = model("openai", "paid-tools", PriceStatus.PAID, setOf(ModelCapability.CHAT, ModelCapability.TOOLS))
        val freeActive = model("openai", "free-tools", PriceStatus.FREE, setOf(ModelCapability.CHAT, ModelCapability.TOOLS))
        val decision = resolve(
            selection = ModelSelection(ModelSelectionMode.AUTO, strictFree = true),
            catalog = listOf(wrongProvider, paidActive, freeActive),
            activeProviderId = "openai",
            constraints = ModelSelectionConstraints(requiredCapabilities = setOf(ModelCapability.CHAT, ModelCapability.TOOLS)),
        )
        assertEquals(ModelDispatchDecision.Selected(freeActive), decision)
    }

    @Test
    fun `auto can select an eligible model from a configured discovered provider`() {
        val anthropic = model("anthropic", "claude-free", PriceStatus.FREE, setOf(ModelCapability.CHAT))
        val decision = resolve(
            selection = ModelSelection(ModelSelectionMode.AUTO, strictFree = true),
            catalog = listOf(anthropic),
            activeProviderId = "openai",
        )
        assertEquals(ModelDispatchDecision.Selected(anthropic), decision)
    }

    @Test
    fun `auto preserves legacy model only when provider has no catalog and cost is not constrained`() {
        val decision = resolve(
            selection = ModelSelection(ModelSelectionMode.AUTO),
            catalog = listOf(model("anthropic", "claude", PriceStatus.FREE)),
            activeProviderId = "openai",
            legacyModelId = "legacy-gpt-model",
        )
        assertEquals(ModelDispatchDecision.LegacyFallback("openai", "legacy-gpt-model"), decision)
    }

    @Test
    fun `auto does not fall back when catalog models fail capability or price constraints`() {
        val decision = resolve(
            selection = ModelSelection(ModelSelectionMode.AUTO, maxInputPerMillionUsd = 0.01),
            catalog = listOf(model("openai", "gpt", PriceStatus.PAID).copy(pricing = ModelPricing(PriceStatus.PAID, 0.5, 1.0))),
            activeProviderId = "openai",
            legacyModelId = "legacy-gpt",
        )
        assertEquals(ModelDispatchDecision.Rejected(ModelDispatchDecision.Rejection.NO_MODEL_WITHIN_PRICE_LIMIT), decision)
    }

    @Test
    fun `strict free rejects unknown pricing rather than claiming free`() {
        val decision = resolve(
            selection = ModelSelection(ModelSelectionMode.AUTO, strictFree = true),
            catalog = listOf(model("openai", "unknown", PriceStatus.UNKNOWN)),
            activeProviderId = "openai",
        )
        assertEquals(ModelDispatchDecision.Rejected(ModelDispatchDecision.Rejection.NO_FREE_MODEL_AVAILABLE), decision)
    }

    @Test
    fun `auto keeps local model routing when no cloud provider is active even in strict free mode`() {
        val decision = resolve(
            selection = ModelSelection(ModelSelectionMode.AUTO, strictFree = true),
            catalog = emptyList(),
            activeProviderId = "",
            legacyModelId = "local-gguf-model",
        )
        assertEquals(ModelDispatchDecision.LegacyFallback("", "local-gguf-model"), decision)
    }

    private fun resolve(
        selection: ModelSelection,
        catalog: List<ProviderModelDescriptor>,
        activeProviderId: String,
        legacyModelId: String = "legacy-model",
        constraints: ModelSelectionConstraints = ModelSelectionConstraints(),
    ) = ModelCenterDispatchPolicy.resolve(selection, catalog, activeProviderId, legacyModelId, constraints)

    private fun model(
        providerId: String,
        id: String,
        price: PriceStatus,
        capabilities: Set<ModelCapability> = setOf(ModelCapability.CHAT),
    ) = ProviderModelDescriptor(
        identity = "$providerId:$id",
        providerId = providerId,
        provider = when (providerId) {
            "anthropic" -> CloudProvider.ANTHROPIC
            else -> CloudProvider.OPENAI
        },
        modelId = id,
        displayName = id,
        capabilities = capabilities,
        verifiedCapabilities = capabilities,
        pricing = if (price == PriceStatus.FREE) ModelPricing(PriceStatus.FREE, 0.0, 0.0, "https://example.test/pricing") else ModelPricing(price),
        lifecycle = ModelLifecycle.ACTIVE,
        availability = ModelAvailability.AVAILABLE,
        discoveredAt = 1L,
        source = CatalogSource.PROVIDER_API,
    )
}
