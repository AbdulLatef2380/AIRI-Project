package com.airi.assistant.ui.generative

import org.junit.Assert.assertEquals
import org.junit.Test

class GenerativeUiComplianceMetricsTest {
    @Test
    fun snapshotUsesTheSameNormalizedProviderKeyAsRecord() {
        GenerativeUiComplianceMetrics.resetForTesting()
        GenerativeUiComplianceMetrics.record("  provider-a  ", GenerativeUiCompileResult.Accepted)

        val snapshot = GenerativeUiComplianceMetrics.snapshot("provider-a")
        assertEquals("provider-a", snapshot.provider)
        assertEquals(1L, snapshot.accepted)
        assertEquals(1L, snapshot.attempts)
    }

    @Test
    fun blankProviderIsStableAndProviderCardinalityIsBounded() {
        GenerativeUiComplianceMetrics.resetForTesting()
        GenerativeUiComplianceMetrics.record(" ", GenerativeUiCompileResult.Accepted)

        assertEquals(1L, GenerativeUiComplianceMetrics.snapshot("").accepted)
        repeat(80) { index ->
            GenerativeUiComplianceMetrics.record("provider-$index", GenerativeUiCompileResult.Accepted)
        }
        assertEquals(0L, GenerativeUiComplianceMetrics.snapshot("provider-79").accepted)
        assertEquals(17L, GenerativeUiComplianceMetrics.snapshot("__other__").accepted)
    }
}
