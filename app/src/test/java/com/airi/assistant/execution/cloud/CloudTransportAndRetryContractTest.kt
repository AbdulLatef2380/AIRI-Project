package com.airi.assistant.execution.cloud

import com.airi.assistant.execution.ExecutionRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking

class CloudTransportAndRetryContractTest {
    @Test
    fun fakeHttpSseTransportCanScriptStatusHeadersAndStreamBodyWithoutNetwork() {
        val fake = ScriptedConnection(
            url = URL("https://fake.test/v1/chat/completions"),
            status = 503,
            headers = mapOf("Retry-After" to "7"),
            body = "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n"
        )
        var opened = ""
        val transport = CloudHttpTransport {
            opened = it
            fake
        }

        val connection = transport.open("https://fake.test/v1/chat/completions")
        assertEquals("https://fake.test/v1/chat/completions", opened)
        assertEquals(503, connection.responseCode)
        assertEquals("7", connection.getHeaderField("Retry-After"))
        assertEquals("data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n", connection.inputStream.bufferedReader().readText())
    }

    @Test
    fun retrySafetyAllowsTransientRetryOnlyBeforeOutputOnAutomaticTextTurn() {
        val textRequest = ExecutionRequest(prompt = "hello")
        assertTrue(CloudRetrySafety.retryableBeforeDispatch(textRequest, emittedAnyToken = false))
        assertFalse(CloudRetrySafety.retryableBeforeDispatch(textRequest, emittedAnyToken = true))
    }

    @Test
    fun partialOutputFailureIsNotRetried() = runBlocking {
        var attempts = 0
        val result = RetryPolicy.withRetry(maxAttempts = 3) {
            attempts++
            val failure = CloudProviderAdapter.AdapterResult.Failure(
                error = "Connection lost after partial output",
                errorType = CloudErrorType.CONNECTION_LOST,
                retryable = true,
            )
            // This mirrors CloudBackend's visible-token failure branch.
            CloudRetrySafety.preventReplayAfterVisibleOutput(failure)
        }

        assertEquals(1, attempts)
        assertFalse((result as CloudProviderAdapter.AdapterResult.Failure).retryable)
    }

    @Test
    fun retrySafetyBlocksForcedToolTurnsEvenWhenNoTokenWasDelivered() {
        val forced = ExecutionRequest(
            prompt = "update the issue",
            toolChoice = ExecutionRequest.ToolChoice.REQUIRED,
        )
        val specific = forced.copy(toolChoice = ExecutionRequest.ToolChoice.SPECIFIC)
        assertFalse(CloudRetrySafety.retryableBeforeDispatch(forced, emittedAnyToken = false))
        assertFalse(CloudRetrySafety.retryableBeforeDispatch(specific, emittedAnyToken = false))
    }

    @Test
    fun providerStatusesHaveDistinctRetryContracts() {
        assertTrue(CloudErrorMapper.map(429, "rate limit").retryable)
        assertTrue(CloudErrorMapper.map(503, "temporarily unavailable").retryable)
        assertFalse(CloudErrorMapper.map(401, "invalid api key").retryable)
        assertFalse(CloudErrorMapper.map(429, "quota exceeded").retryable)
    }

    private class ScriptedConnection(
        url: URL,
        private val status: Int,
        private val headers: Map<String, String>,
        body: String,
    ) : HttpURLConnection(url) {
        private val input = body.toByteArray().let(::ByteArrayInputStream)
        private val output = ByteArrayOutputStream()

        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = status
        override fun getHeaderField(name: String): String? = headers[name]
        override fun getInputStream() = input
        override fun getOutputStream() = output
    }
}
