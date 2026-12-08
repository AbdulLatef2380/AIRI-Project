package com.airi.assistant.execution.modelcenter

import com.airi.assistant.execution.CloudProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class ProviderModelDiscoveryTest {
    @Test
    fun `anthropic sends documented key and version headers and follows after_id`() = runBlocking {
        val transport = FakeTransport(
            ProviderDiscoveryHttpResponse(200, """{"data":[{"id":"claude-a"}],"has_more":true,"last_id":"claude-a"}"""),
            ProviderDiscoveryHttpResponse(200, """{"data":[{"id":"claude-b"}],"has_more":false,"last_id":"claude-b"}"""),
        )
        val result = discovery("anthropic", CloudProvider.ANTHROPIC, "https://api.anthropic.com/v1/models", transport)
            .discover(connection("anthropic", CloudProvider.ANTHROPIC), "secret-test-key")

        assertTrue(result is DiscoveryResult.Success)
        assertEquals(listOf("claude-a", "claude-b"), (result as DiscoveryResult.Success).models.map { it.modelId })
        assertEquals(2, transport.requests.size)
        assertTrue(transport.requests[0].url.endsWith("/v1/models"))
        assertTrue(transport.requests[1].url.endsWith("?after_id=claude-a"))
        assertEquals("secret-test-key", transport.requests[0].headers["x-api-key"])
        assertEquals("2023-06-01", transport.requests[0].headers["anthropic-version"])
        assertNull(transport.requests[0].headers["Authorization"])
    }

    @Test
    fun `gemini passes nextPageToken unchanged as pageToken and API key by documented query`() = runBlocking {
        val transport = FakeTransport(
            ProviderDiscoveryHttpResponse(200, """{"models":[{"name":"models/gemini-a"}],"nextPageToken":"opaque + token"}"""),
            ProviderDiscoveryHttpResponse(200, """{"models":[{"name":"models/gemini-b"}]}"""),
        )
        val result = discovery("gemini", CloudProvider.GEMINI, "https://generativelanguage.googleapis.com/v1beta/models", transport)
            .discover(connection("gemini", CloudProvider.GEMINI), "key with spaces")

        assertEquals(listOf("gemini-a", "gemini-b"), (result as DiscoveryResult.Success).models.map { it.modelId })
        assertTrue(transport.requests[0].url.contains("key=key+with+spaces"))
        assertTrue(transport.requests[1].url.contains("pageToken=opaque+%2B+token"))
        assertFalse(transport.requests[0].headers.containsKey("Authorization"))
    }

    @Test
    fun `openrouter follows only same-origin documented links next`() = runBlocking {
        val transport = FakeTransport(
            ProviderDiscoveryHttpResponse(200, """{"data":[{"id":"vendor/a"}],"total_count":2,"links":{"next":"/api/v1/models?offset=1&limit=500"}}"""),
            ProviderDiscoveryHttpResponse(200, """{"data":[{"id":"vendor/b"}],"total_count":2,"links":{"next":null}}"""),
        )
        val result = discovery("openrouter", CloudProvider.OPENROUTER, "https://openrouter.ai/api/v1/models", transport, requiresKey = false)
            .discover(connection("openrouter", CloudProvider.OPENROUTER), "")

        assertEquals(2, (result as DiscoveryResult.Success).models.size)
        assertTrue(transport.requests.first().url.contains("offset=0&limit=500"))
        assertEquals("https://openrouter.ai/api/v1/models?offset=1&limit=500", transport.requests[1].url)
    }

    @Test
    fun `openrouter rejects next link to another host`() = runBlocking {
        val transport = FakeTransport(
            ProviderDiscoveryHttpResponse(200, """{"data":[{"id":"vendor/a"}],"links":{"next":"https://attacker.example/collect"}}"""),
        )
        val result = discovery("openrouter", CloudProvider.OPENROUTER, "https://openrouter.ai/api/v1/models", transport, requiresKey = false)
            .discover(connection("openrouter", CloudProvider.OPENROUTER), "")

        assertEquals(DiscoveryFailureKind.PARSE, (result as DiscoveryResult.Failure).failure.kind)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun `providers without documented pagination are requested only once`() = runBlocking {
        val transport = FakeTransport(
            ProviderDiscoveryHttpResponse(200, """{"data":[{"id":"gpt-a"}],"has_more":true,"last_id":"gpt-a"}"""),
        )
        val result = discovery("openai", CloudProvider.OPENAI, "https://api.openai.com/v1/models", transport)
            .discover(connection("openai", CloudProvider.OPENAI), "test-key")

        assertTrue(result is DiscoveryResult.Success)
        assertEquals(1, transport.requests.size)
        assertEquals("Bearer test-key", transport.requests.single().headers["Authorization"])
    }

    @Test
    fun `HTTP authentication permission rate limit and server errors are classified safely`() = runBlocking {
        val expected = mapOf(
            401 to DiscoveryFailureKind.INVALID_KEY,
            403 to DiscoveryFailureKind.FORBIDDEN,
            429 to DiscoveryFailureKind.RATE_LIMITED,
            503 to DiscoveryFailureKind.SERVER,
        )
        expected.forEach { (code, kind) ->
            val result = discovery("openai", CloudProvider.OPENAI, "https://api.openai.com/v1/models", FakeTransport(
                ProviderDiscoveryHttpResponse(code, "secret-test-key must not appear in this body"),
            )).discover(connection("openai", CloudProvider.OPENAI), "secret-test-key")
            val failure = (result as DiscoveryResult.Failure).failure
            assertEquals("HTTP $code", kind, failure.kind)
            assertEquals(code, failure.httpCode)
            assertFalse(failure.safeMessage.contains("secret-test-key"))
        }
    }

    @Test
    fun `timeout network failure and malformed JSON map to stable failure categories`() = runBlocking {
        val timeout = discovery("openai", CloudProvider.OPENAI, "https://api.openai.com/v1/models", FakeTransport { throw SocketTimeoutException() })
            .discover(connection("openai", CloudProvider.OPENAI), "test-key") as DiscoveryResult.Failure
        assertEquals(DiscoveryFailureKind.TIMEOUT, timeout.failure.kind)

        val network = discovery("openai", CloudProvider.OPENAI, "https://api.openai.com/v1/models", FakeTransport { throw IOException() })
            .discover(connection("openai", CloudProvider.OPENAI), "test-key") as DiscoveryResult.Failure
        assertEquals(DiscoveryFailureKind.NETWORK, network.failure.kind)

        val malformed = discovery("openai", CloudProvider.OPENAI, "https://api.openai.com/v1/models", FakeTransport(
            ProviderDiscoveryHttpResponse(200, "not-json"),
        )).discover(connection("openai", CloudProvider.OPENAI), "test-key") as DiscoveryResult.Failure
        assertEquals(DiscoveryFailureKind.PARSE, malformed.failure.kind)
    }

    @Test
    fun `Groq discovery rejects missing API key even though legacy runtime calls it custom`() = runBlocking {
        val transport = FakeTransport(ProviderDiscoveryHttpResponse(200, """{"data":[{"id":"model"}]}"""))
        val result = discovery("groq", CloudProvider.CUSTOM, "https://api.groq.com/openai/v1/models", transport, requiresKey = true)
            .discover(connection("groq", CloudProvider.CUSTOM), "")

        assertEquals(DiscoveryFailureKind.INVALID_KEY, (result as DiscoveryResult.Failure).failure.kind)
        assertTrue(transport.requests.isEmpty())
    }

    private fun discovery(
        id: String,
        provider: CloudProvider,
        endpoint: String,
        transport: FakeTransport,
        requiresKey: Boolean = true,
    ) = HttpProviderModelDiscovery(id, provider, endpoint, requiresApiKey = requiresKey, transport = transport)

    private fun connection(id: String, provider: CloudProvider) = ProviderConnection(
        providerId = id,
        provider = provider,
        endpoint = "https://example.test/models",
        credentialRef = provider.name.lowercase(),
    )

    private class FakeTransport private constructor(
        private val responder: (ProviderDiscoveryHttpRequest, Int) -> ProviderDiscoveryHttpResponse,
    ) : ProviderDiscoveryHttpTransport {
        val requests = mutableListOf<ProviderDiscoveryHttpRequest>()

        constructor(vararg responses: ProviderDiscoveryHttpResponse) : this({ _, index -> responses[index] })
        constructor(responder: (ProviderDiscoveryHttpRequest) -> ProviderDiscoveryHttpResponse) : this({ request, _ -> responder(request) })

        override fun execute(request: ProviderDiscoveryHttpRequest): ProviderDiscoveryHttpResponse {
            requests += request
            return responder(request, requests.lastIndex)
        }
    }
}
