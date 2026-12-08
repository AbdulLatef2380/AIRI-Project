package com.airi.assistant.execution.modelcenter

import com.airi.assistant.execution.CloudProvider
import org.junit.Assert.*
import org.junit.Test

class ModelCenterContractTest {
    @Test
    fun `openai parser creates stable identity and capabilities`() {
        val models = ProviderModelParsers.openAiCompatible(
            "openai", CloudProvider.OPENAI,
            """{"data":[{"id":"gpt-4o","context_length":128000,"supported_parameters":["tools","response_format"]}]}""",
            now = 10L,
        )
        assertEquals("openai:gpt-4o", models.single().identity)
        assertTrue(ModelCapability.TOOLS in models.single().capabilities)
        assertTrue(ModelCapability.JSON in models.single().capabilities)
        assertEquals(PriceStatus.UNKNOWN, models.single().pricing.status)
    }

    @Test
    fun `anthropic and gemini parsers normalize provider model names`() {
        val anthropic = ProviderModelParsers.anthropic(
            """{"data":[{"id":"claude-3-5-sonnet","context_window":200000}]}""", 1L
        ).single()
        assertEquals("anthropic:claude-3-5-sonnet", anthropic.identity)
        assertEquals(200000, anthropic.contextTokens)

        val gemini = ProviderModelParsers.gemini(
            """{"models":[{"name":"models/gemini-1.5-pro","inputTokenLimit":1000000,"supportedGenerationMethods":["generateContent"]}]}""", 1L
        ).single()
        assertEquals("gemini:gemini-1.5-pro", gemini.identity)
        assertTrue(ModelCapability.LONG_CONTEXT in gemini.capabilities)
        assertFalse(ModelCapability.JSON in gemini.capabilities)
    }

    @Test
    fun `catalog filters non-model entries and only accepts explicit capabilities`() {
        val models = ProviderModelParsers.openAiCompatible(
            "openai", CloudProvider.OPENAI,
            """{"data":[{"id":"embedding","type":"embedding"},{"id":"chat","type":"model","supported_parameters":["tools"]}]}""",
            now = 1L,
        )
        assertEquals(listOf("chat"), models.map { it.modelId })
        assertTrue(ModelCapability.TOOLS in models.single().verifiedCapabilities)
    }

    @Test
    fun `missing provider pricing remains unknown rather than becoming free`() {
        val model = ProviderModelParsers.openAiCompatible(
            "kimi", CloudProvider.KIMI, """{"data":[{"id":"moonshot-v1"}]}""", 1L
        ).single()
        assertEquals(PriceStatus.UNKNOWN, model.pricing.status)
        assertNull(model.pricing.inputPerMillionUsd)
        assertNull(model.pricing.outputPerMillionUsd)
    }

    @Test
    fun `openrouter parser converts documented per token prices and preserves unknown`() {
        val body = """{"data":[{"id":"qwen/free","pricing":{"prompt":"0","completion":"0"}},{"id":"paid/model","pricing":{"prompt":"0.000001","completion":"0.000002"}}]}"""
        val models = ProviderModelParsers.openRouter(body, 20L)
        assertEquals(PriceStatus.FREE, models[0].pricing.status)
        assertEquals(1.0, requireNotNull(models[1].pricing.inputPerMillionUsd), 0.0)
        assertEquals(PriceStatus.PAID, models[1].pricing.status)
    }

    @Test
    fun `manual selection never silently switches model`() {
        val models = listOf(
            model("openai", "a", PriceStatus.FREE),
            model("openai", "b", PriceStatus.FREE),
        )
        val selected = models.select(
            ModelSelection(ModelSelectionMode.MANUAL, "openai", "missing"),
            ModelSelectionConstraints(allowPaid = false, allowUnknownPrice = false),
        )
        assertNull(selected)
    }

    @Test
    fun `strict free rejects paid and unknown models`() {
        val models = listOf(model("openai", "paid", PriceStatus.PAID), model("openai", "unknown", PriceStatus.UNKNOWN))
        assertNull(models.select(ModelSelection(strictFree = true), ModelSelectionConstraints()))
    }

    @Test
    fun `auto selection is deterministic and prefers documented free tool model`() {
        val free = model("openai", "free", PriceStatus.FREE).copy(capabilities = setOf(ModelCapability.CHAT, ModelCapability.TOOLS))
        val paid = model("openai", "paid", PriceStatus.PAID).copy(contextTokens = 1_000_000)
        val selected = listOf(paid, free).select(ModelSelection(), ModelSelectionConstraints())
        assertEquals("free", selected?.modelId)
    }

    private fun model(provider: String, id: String, status: PriceStatus) = ProviderModelDescriptor(
        identity = "$provider:$id", providerId = provider, provider = CloudProvider.OPENAI,
        modelId = id, displayName = id, pricing = if (status == PriceStatus.FREE) {
            ModelPricing(status = status, inputPerMillionUsd = 0.0, outputPerMillionUsd = 0.0, sourceUrl = "https://example.test/pricing")
        } else ModelPricing(status = status), discoveredAt = 1L,
        source = CatalogSource.PROVIDER_API, availability = ModelAvailability.AVAILABLE,
    )
}
