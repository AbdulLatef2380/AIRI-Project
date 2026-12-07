package com.airi.assistant.execution.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudErrorMapperTest {

    @Test
    fun genericProviderBodiesNeverAppearInMappedMessage() {
        val privateBody = "request contained api_key=super_secret_value and /data/user/0/com.airi/files/private.txt"

        val invalidRequest = CloudErrorMapper.map(400, privateBody)
        val unknownFailure = CloudErrorMapper.map(418, privateBody)

        assertEquals(CloudErrorType.INVALID_REQUEST, invalidRequest.type)
        assertEquals(CloudErrorType.UNKNOWN, unknownFailure.type)
        assertEquals("Provider rejected the request (HTTP 400)", invalidRequest.message)
        assertEquals("Provider request failed (HTTP 418)", unknownFailure.message)
        assertFalse(invalidRequest.message.contains("super_secret_value"))
        assertFalse(invalidRequest.message.contains("/data/user/0"))
        assertFalse(unknownFailure.message.contains("super_secret_value"))
        assertFalse(unknownFailure.message.contains("/data/user/0"))
    }

    @Test
    fun bodyStillSupportsLocalClassificationWithoutBeingReturned() {
        val mapped = CloudErrorMapper.map(
            400,
            "context_length_exceeded; user prompt carried local context"
        )

        assertEquals(CloudErrorType.CONTEXT_LENGTH, mapped.type)
        assertTrue(mapped.message.contains("context window"))
        assertFalse(mapped.message.contains("local context"))
    }

    @Test
    fun toolSchemaRejectionIsActionableButDoesNotExposeProviderBody() {
        val mapped = CloudErrorMapper.map(
            400,
            "Invalid function parameters: property count has unknown type INT; api_key=secret",
        )

        assertEquals(CloudErrorType.TOOL_SCHEMA_INVALID, mapped.type)
        assertFalse(mapped.retryable)
        assertTrue(mapped.message.contains("tool schema"))
        assertFalse(mapped.message.contains("INT"))
        assertFalse(mapped.message.contains("secret"))
    }

    @Test
    fun permanentClientErrorsAreNotRetryable() {
        assertEquals(CloudErrorType.INVALID_REQUEST, CloudErrorMapper.map(400, "bad syntax").type)
        assertEquals(CloudErrorType.UNAUTHORIZED, CloudErrorMapper.map(401, "invalid key").type)
        assertEquals(CloudErrorType.UNAUTHORIZED, CloudErrorMapper.map(403, "permission denied").type)
        assertEquals(CloudErrorType.MODEL_NOT_FOUND, CloudErrorMapper.map(404, "model not found").type)
        assertFalse(CloudErrorMapper.map(400, "bad syntax").retryable)
        assertFalse(CloudErrorMapper.map(404, "model not found").retryable)
    }

    @Test
    fun transientErrorsAreRetryableAndQuotaIsNot() {
        assertTrue(CloudErrorMapper.map(408, "timeout").retryable)
        assertTrue(CloudErrorMapper.map(429, "rate limit exceeded").retryable)
        assertFalse(CloudErrorMapper.map(429, "quota exceeded").retryable)
        assertTrue(CloudErrorMapper.map(500, "server").retryable)
        assertTrue(CloudErrorMapper.map(503, "unavailable").retryable)
        assertTrue(CloudErrorMapper.map(504, "gateway timeout").retryable)
    }

    @Test
    fun structuredProviderCodesAreClassifiedWithoutReadingErrorMessages() {
        val rateLimit = CloudErrorMapper.mapStructuredProviderError(
            code = "rate_limit_exceeded", type = "rate_limit_error"
        )
        val quota = CloudErrorMapper.mapStructuredProviderError(
            code = "insufficient_quota", type = "insufficient_quota"
        )
        val auth = CloudErrorMapper.mapStructuredProviderError(
            code = "401", status = "UNAUTHENTICATED"
        )
        val filtered = CloudErrorMapper.mapStructuredProviderError(
            code = "", status = "SAFETY"
        )

        assertEquals(CloudErrorType.RATE_LIMITED, rateLimit.type)
        assertTrue(rateLimit.retryable)
        assertEquals(CloudErrorType.QUOTA_EXCEEDED, quota.type)
        assertFalse(quota.retryable)
        assertEquals(CloudErrorType.UNAUTHORIZED, auth.type)
        assertEquals(CloudErrorType.CONTENT_FILTERED, filtered.type)
        assertFalse(filtered.message.contains("private"))
    }

    @Test
    fun normalizedResultCarriesSafeProviderCodeAndRetryAfter() {
        val mapped = CloudErrorMapper.map(
            httpCode = 429,
            body = "rate limit exceeded",
            retryAfterHeader = "7",
            provider = "openai",
            nowMs = 10_000L,
        )

        assertEquals(CloudErrorType.RATE_LIMITED, mapped.type)
        assertEquals(7_000L, mapped.retryAfterMs)
        assertEquals("openai", mapped.provider)
        assertEquals("RATE_LIMITED", mapped.safeCode)
        assertFalse(mapped.needsUserAction)
    }

    @Test
    fun ambiguous429DoesNotBecomeQuotaAndFinancialLimitsNeedUserAction() {
        val rate = CloudErrorMapper.map(429, "request throttled")
        val spend = CloudErrorMapper.mapStructuredProviderError(code = "spend_limit")
        val credit = CloudErrorMapper.mapStructuredProviderError(code = "credit_exhausted")

        assertEquals(CloudErrorType.RATE_LIMITED, rate.type)
        assertEquals(CloudErrorType.SPEND_LIMIT, spend.type)
        assertEquals(CloudErrorType.CREDIT_EXHAUSTED, credit.type)
        assertTrue(spend.needsUserAction)
        assertTrue(credit.needsUserAction)
        assertFalse(rate.needsUserAction)
    }

    @Test
    fun retryAfterHttpDateIsConvertedToBoundedDelay() {
        val mapped = CloudErrorMapper.map(
            httpCode = 503,
            body = "overloaded",
            retryAfterHeader = "Thu, 01 Jan 1970 00:00:12 GMT",
            nowMs = 10_000L,
        )

        assertEquals(2_000L, mapped.retryAfterMs)
        assertEquals(CloudErrorType.TEMPORARY_OVERLOAD, mapped.type)
    }

    @Test
    fun geminiRetryInfoBodyIsUsedWhenHeaderIsAbsent() {
        val mapped = CloudErrorMapper.map(
            httpCode = 429,
            body = "{\"error\":{\"status\":\"RESOURCE_EXHAUSTED\",\"details\":[{" +
                "\"@type\":\"type.googleapis.com/google.rpc.RetryInfo\",\"retryDelay\":\"7.5s\"}]}}",
        )

        assertEquals(CloudErrorType.RATE_LIMITED, mapped.type)
        assertEquals(7_500L, mapped.retryAfterMs)
    }

    @Test
    fun quotaWindowPerMinuteRemainsRetryableButDailyQuotaIsPermanent() {
        val perMinute = CloudErrorMapper.map(
            429,
            "RESOURCE_EXHAUSTED: quota exceeded for requests per minute; retryDelay=3s",
        )
        val daily = CloudErrorMapper.map(
            429,
            "RESOURCE_EXHAUSTED: daily quota exceeded",
        )

        assertEquals(CloudErrorType.RATE_LIMITED, perMinute.type)
        assertTrue(perMinute.retryable)
        assertEquals(CloudErrorType.QUOTA_EXCEEDED, daily.type)
        assertFalse(daily.retryable)
    }

    @Test
    fun structuredRetryDelayIsPreservedWithoutProviderText() {
        val mapped = CloudErrorMapper.mapStructuredProviderError(
            code = "resource_exhausted",
            status = "RESOURCE_EXHAUSTED",
            retryAfterMs = 4_250L,
            provider = "gemini",
        )

        assertEquals(CloudErrorType.RATE_LIMITED, mapped.type)
        assertEquals(4_250L, mapped.retryAfterMs)
        assertEquals("gemini", mapped.provider)
        assertFalse(mapped.message.contains("resource_exhausted"))
    }

    @Test
    fun structuredOverloadAndInternalCodesRemainTypedAndSafe() {
        val overload = CloudErrorMapper.mapStructuredProviderError(code = "provider_overloaded")
        val internal = CloudErrorMapper.mapStructuredProviderError(code = "internal")

        assertEquals(CloudErrorType.PROVIDER_OVERLOADED, overload.type)
        assertTrue(overload.retryable)
        assertEquals(CloudErrorType.TEMPORARY_OVERLOAD, internal.type)
        assertTrue(internal.retryable)
        listOf(overload, internal).forEach { mapped ->
            assertEquals(mapped.type.name, mapped.safeCode)
            assertFalse(mapped.message.contains("provider_overloaded"))
        }
    }
}
