package com.airi.assistant.connector.mcp.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class OkHttpMcpHttp(
    private val client: OkHttpClient = com.airi.assistant.net.SharedHttp.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
) : McpHttp {
    override suspend fun exchange(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        isFinalEvent: (String) -> Boolean,
    ): McpHttpResponse = withContext(Dispatchers.IO) {
        val contentType = headers["Content-Type"]?.toMediaType()
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            // toByteArray keeps the declared Content-Type free of an appended charset.
            .method(method, body?.toByteArray(Charsets.UTF_8)?.toRequestBody(contentType))
            .build()
        client.newCall(request).execute().use { response ->
            val responseHeaders = response.headers.names().associateWith { response.header(it).orEmpty() }
            val source = response.body?.source()
            val text = when {
                source == null -> ""
                response.header("Content-Type").orEmpty().startsWith("text/event-stream") ->
                    firstSseEvent({ source.readUtf8Line() }, isFinalEvent)
                else -> {
                    if (source.request(MAX_MCP_BODY_CHARS.toLong() + 1)) throw java.io.IOException("MCP response too large")
                    source.readUtf8()
                }
            }
            McpHttpResponse(response.code, responseHeaders, text)
        }
    }
}
