package com.airi.assistant.connector.oauth.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Raw provider answer. [body] may contain secrets: never log it. */
class OAuthHttpResponse(val status: Int, val body: String) {
    override fun toString(): String = "OAuthHttpResponse(status=$status, body=<redacted>)"
}

/**
 * Minimal form-POST seam for OAuth endpoints. Implementations must not log URLs with
 * query strings, request forms or response bodies. I/O failures are thrown as
 * [java.io.IOException]; the engines translate them into safe failure codes.
 */
interface OAuthHttpTransport {
    suspend fun postForm(url: String, form: Map<String, String>): OAuthHttpResponse
}

class OkHttpOAuthTransport(
    private val client: OkHttpClient = defaultClient(),
) : OAuthHttpTransport {
    override suspend fun postForm(url: String, form: Map<String, String>): OAuthHttpResponse =
        withContext(Dispatchers.IO) {
            val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .post(body)
                .build()
            client.newCall(request).execute().use { response ->
                OAuthHttpResponse(response.code, response.body?.string().orEmpty())
            }
        }

    private companion object {
        fun defaultClient(): OkHttpClient = com.airi.assistant.net.SharedHttp.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
