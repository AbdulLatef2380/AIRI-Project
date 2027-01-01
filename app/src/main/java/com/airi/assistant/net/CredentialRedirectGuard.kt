package com.airi.assistant.net

import okhttp3.Interceptor
import okhttp3.Response

/**
 * Keeps provider API keys on the host they were sent to.
 *
 * On a redirect to another host OkHttp removes only `Authorization`; keys carried in provider
 * specific headers would follow the redirect. Install as a *network* interceptor, which sees every
 * redirected request.
 */
object CredentialRedirectGuard : Interceptor {
    val KEY_HEADERS = listOf("x-api-key", "x-goog-api-key", "api-key", "xi-api-key", "Ocp-Apim-Subscription-Key")

    /** True when a request to [targetHost] must not carry a key meant for [originalHost]. */
    fun leavesOrigin(originalHost: String, targetHost: String): Boolean =
        !originalHost.equals(targetHost, ignoreCase = true)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!leavesOrigin(chain.call().request().url.host, request.url.host)) return chain.proceed(request)
        val stripped = request.newBuilder()
        KEY_HEADERS.forEach(stripped::removeHeader)
        return chain.proceed(stripped.build())
    }
}
