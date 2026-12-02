package com.airi.assistant.connector.app

/** Provider-neutral refresh-token rotation rules. Never returns or logs token values. */
internal object OAuthRefreshRotationPolicy {
    fun effectiveRefreshToken(returned: String?, previous: String): String =
        returned?.trim()?.takeIf { it.isNotEmpty() } ?: previous

    fun shouldRevokeRefreshFailure(httpStatus: Int, providerError: String?): Boolean =
        httpStatus == 400 && providerError == "invalid_grant"
}
