package com.airi.assistant.ai.adaptive

import com.airi.assistant.ai.PerformanceMode
import org.junit.Assert.*
import org.junit.Test

class AdaptiveInferenceTest {
    private fun budget(draft: Long? = 0L) = InferenceMemoryBudget(
        mainModelMb = 3000L, kvCacheMb = 500L, draftModelMb = draft,
        embeddingModelMb = 200L, visionProjectorMb = 100L, runtimeOverheadMb = 500L, safetyMarginMb = 500L
    )

    @Test fun automaticPressureDowngradesWithoutChangingModelIdentity() {
        val profile = LocalInferencePolicy.resolve(
            DeviceResourceSnapshot(8000, 600, 8, thermal = ThermalLevel.SEVERE, memoryPressure = MemoryPressure.CRITICAL),
            InferenceResourceRequest("selected-model", "Q4_K_M", PerformanceMode.QUALITY, budget()), true, AdaptiveMode.AUTOMATIC
        )
        assertEquals(PerformanceMode.FAST, profile.mode)
        assertEquals("selected-model", profile.modelId)
        assertEquals("Q4_K_M", profile.quantization)
        assertFalse(profile.automaticUpgradeAllowed)
    }

    @Test fun unknownMetadataFailsSafeAndDoesNotEnableSpeculation() {
        val profile = LocalInferencePolicy.resolve(
            DeviceResourceSnapshot(8000, 7000, 8),
            InferenceResourceRequest("m", "unknown", PerformanceMode.QUALITY, budget(draft = null), selectedModelKnown = false), true, AdaptiveMode.AUTOMATIC
        )
        assertTrue(profile.reasons.any { it.contains("unknown") })
        assertFalse(profile.speculativeAllowed)
    }

    @Test fun manualModePreservesRequestedModeUnderNonCriticalPressure() {
        val profile = LocalInferencePolicy.resolve(
            DeviceResourceSnapshot(8000, 6000, 8, thermal = ThermalLevel.MODERATE, memoryPressure = MemoryPressure.LOW),
            InferenceResourceRequest("m", "Q5", PerformanceMode.QUALITY, budget()), true, AdaptiveMode.MANUAL
        )
        assertEquals(PerformanceMode.QUALITY, profile.mode)
        assertTrue(profile.reasons.contains("manual_mode_preserved"))
    }

    @Test fun lifecycleGateRejectsGenerationAndCooldownRebuilds() {
        var now = 1000L
        val gate = InferenceLifecycleGate(30_000L) { now }
        val p = InferenceProfile("m", "Q4", PerformanceMode.BALANCED, 2048, 4, true, listOf("x"), 4800, false, false)
        assertFalse(gate.shouldApply(p, generationInFlight = true))
        assertTrue(gate.shouldApply(p, generationInFlight = false))
        gate.markApplied(p)
        assertFalse(gate.shouldApply(p.copy(mode = PerformanceMode.FAST), generationInFlight = false))
        now += 30_001L
        assertTrue(gate.shouldApply(p.copy(mode = PerformanceMode.FAST), generationInFlight = false))
    }

    @Test fun budgetSumsAllResidentResourcesAndUnknownIsNotFit() {
        assertEquals(4800L, budget().requiredMb)
        assertFalse(budget(draft = null).fits(100_000))
        assertTrue(budget().fits(5_000))
    }
}
