package com.airi.assistant.execution.backend

import com.airi.assistant.execution.ExecutionFailure
import com.airi.assistant.execution.cloud.CloudErrorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudExecutionFailureMapperTest {
    @Test
    fun rateLimitMappingPreservesProviderRetryAndPartialOutputMetadata() {
        val first = CloudExecutionFailureMapper.map(
            errorType = CloudErrorType.RATE_LIMITED,
            providerId = "openai",
            modelId = "gpt-test",
            retryable = true,
            retryAfterMs = 12_500L,
            partialOutputExists = true,
            safeMessage = "The provider is temporarily rate-limiting requests.",
        )
        val differentProse = CloudExecutionFailureMapper.map(
            errorType = CloudErrorType.RATE_LIMITED,
            providerId = "openai",
            modelId = "gpt-test",
            retryable = true,
            retryAfterMs = 12_500L,
            partialOutputExists = true,
            safeMessage = "Credentials are invalid and the request was rejected.",
        )

        assertEquals(ExecutionFailure.Type.PROVIDER_RATE_LIMIT, first.type)
        assertEquals(first.type, differentProse.type)
        assertEquals(ExecutionFailure.Stage.PROVIDER, first.stage)
        assertEquals("openai", first.providerId)
        assertEquals("gpt-test", first.modelId)
        assertTrue(first.retryable)
        assertEquals(12_500L, first.retryAfterMs)
        assertTrue(first.partialOutputExists)
        assertEquals(ExecutionFailure.RecoveryAction.RETRY_AFTER_DELAY, first.recoveryAction)
        assertEquals("cloud_rate_limited", first.code)
    }

    @Test
    fun quotaFailureUsesBillingRecoveryWithoutRetryDelayInference() {
        val failure = CloudExecutionFailureMapper.map(
            errorType = CloudErrorType.QUOTA_EXCEEDED,
            providerId = "gemini",
            modelId = null,
            retryable = false,
            retryAfterMs = null,
            partialOutputExists = false,
            safeMessage = "Cloud quota reached.",
        )

        assertEquals(ExecutionFailure.Type.PROVIDER_QUOTA_EXHAUSTED, failure.type)
        assertEquals(ExecutionFailure.RecoveryAction.CHANGE_PROVIDER, failure.recoveryAction)
        assertEquals("gemini", failure.providerId)
    }
}
