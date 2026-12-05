package com.airi.assistant.ui.generative

import org.junit.Assert.assertEquals
import org.junit.Test

class GenerativeUiComplianceMetricsTest {
    private val accepted = GenerativeUiCompileResult.Accepted(
        CompiledGenerativeUi(
            document = GenerativeUiDocument(
                version = 1,
                title = null,
                description = null,
                blocks = emptyList(),
            ),
            surroundingText = "",
        ),
    )

    @Test
    fun snapshotUsesTheSameNormalizedProviderKeyAsRecord() {
        GenerativeUiComplianceMetrics.resetForTesting()
        GenerativeUiComplianceMetrics.record("  provider-a  ", accepted)

        val snapshot = GenerativeUiComplianceMetrics.snapshot("provider-a")
        assertEquals("provider-a", snapshot.provider)
        assertEquals(1L, snapshot.accepted)
        assertEquals(1L, snapshot.attempts)
    }

    @Test
    fun blankProviderIsStableAndProviderCardinalityIsBounded() {
        GenerativeUiComplianceMetrics.resetForTesting()
        GenerativeUiComplianceMetrics.record(" ", accepted)

        assertEquals(1L, GenerativeUiComplianceMetrics.snapshot("").accepted)
        repeat(80) { index ->
            GenerativeUiComplianceMetrics.record("provider-$index", accepted)
        }
        assertEquals(0L, GenerativeUiComplianceMetrics.snapshot("provider-79").accepted)
        assertEquals(17L, GenerativeUiComplianceMetrics.snapshot("__other__").accepted)
    }
}
