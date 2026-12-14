package com.airi.assistant.ai.adaptive

import com.airi.assistant.ai.PerformanceMode
import com.airi.assistant.ai.effectiveThreads

/** Thermal signal deliberately uses an app-owned scale so policy tests do not depend on Android. */
enum class ThermalLevel { UNKNOWN, NOMINAL, MODERATE, SEVERE, CRITICAL }
enum class MemoryPressure { UNKNOWN, NORMAL, LOW, CRITICAL }
enum class AdaptiveMode { AUTOMATIC, MANUAL }

data class DeviceResourceSnapshot(
    val totalRamMb: Long?,
    val availableRamMb: Long?,
    val cpuCores: Int?,
    val thermal: ThermalLevel = ThermalLevel.UNKNOWN,
    val batteryPercent: Int? = null,
    val powerSave: Boolean = false,
    val freeStorageMb: Long? = null,
    val memoryPressure: MemoryPressure = MemoryPressure.UNKNOWN,
    val timestampElapsedMs: Long = 0L,
) {
    val isPressure: Boolean get() = thermal >= ThermalLevel.MODERATE || memoryPressure >= MemoryPressure.LOW || powerSave
}

data class InferenceMemoryBudget(
    val mainModelMb: Long?,
    val kvCacheMb: Long?,
    val draftModelMb: Long? = 0L,
    val embeddingModelMb: Long? = 0L,
    val visionProjectorMb: Long? = 0L,
    val runtimeOverheadMb: Long? = 512L,
    val safetyMarginMb: Long? = 512L,
) {
    val requiredMb: Long? get() = listOf(mainModelMb, kvCacheMb, draftModelMb, embeddingModelMb, visionProjectorMb, runtimeOverheadMb, safetyMarginMb)
        .fold(0L) { acc, value -> value?.let { acc + it } ?: return null }
    fun fits(availableMb: Long?): Boolean = requiredMb != null && availableMb != null && availableMb >= requiredMb!!
}

data class InferenceResourceRequest(
    val modelId: String,
    val quantization: String,
    val requestedMode: PerformanceMode,
    val budget: InferenceMemoryBudget,
    val selectedModelKnown: Boolean = true,
)

data class InferenceProfile(
    val modelId: String,
    val quantization: String,
    val mode: PerformanceMode,
    val contextSize: Int,
    val threads: Int,
    val adaptive: Boolean,
    val reasons: List<String>,
    val budgetMb: Long?,
    val automaticUpgradeAllowed: Boolean,
    val speculativeAllowed: Boolean,
) {
    val explanation: String get() = reasons.joinToString(separator = "; ")
}

/**
 * Single deterministic authority for local inference decisions. It only resolves
 * llama.cpp parameters already supported by AIRI; it never selects another model.
 */
object LocalInferencePolicy {
    fun resolve(
        snapshot: DeviceResourceSnapshot,
        request: InferenceResourceRequest,
        adaptiveEnabled: Boolean,
        mode: AdaptiveMode,
    ): InferenceProfile {
        val reasons = mutableListOf<String>()
        var target = request.requestedMode
        val pressure = snapshot.memoryPressure == MemoryPressure.CRITICAL || snapshot.thermal >= ThermalLevel.SEVERE
        val low = snapshot.memoryPressure == MemoryPressure.LOW || snapshot.thermal == ThermalLevel.MODERATE || snapshot.powerSave
        if (!request.selectedModelKnown) reasons += "model_metadata_unknown_fail_safe"
        if (request.budget.requiredMb == null) reasons += "resource_metadata_unknown"
        if (!adaptiveEnabled || mode == AdaptiveMode.MANUAL) {
            reasons += if (adaptiveEnabled) "manual_mode_preserved" else "adaptive_disabled"
        } else {
            if (pressure) {
                target = PerformanceMode.FAST
                reasons += "critical_memory_or_thermal_pressure"
            } else if (low && target == PerformanceMode.QUALITY) {
                target = PerformanceMode.BALANCED
                reasons += "sustained_resource_pressure"
            } else if (snapshot.isPressure) reasons += "pressure_guard_no_upgrade"
        }
        if (snapshot.availableRamMb != null && request.budget.requiredMb != null && !request.budget.fits(snapshot.availableRamMb)) {
            target = PerformanceMode.FAST
            reasons += "budget_exceeds_available_ram"
        }
        val upgradeAllowed = adaptiveEnabled && mode == AdaptiveMode.AUTOMATIC && !snapshot.isPressure && request.budget.requiredMb != null
        val speculativeAllowed = upgradeAllowed && request.budget.draftModelMb != null && request.budget.fits(snapshot.availableRamMb)
        return InferenceProfile(request.modelId, request.quantization, target, target.nCtx, target.effectiveThreads,
            adaptiveEnabled, reasons.ifEmpty { listOf("requested_profile_accepted") }, request.budget.requiredMb,
            upgradeAllowed, speculativeAllowed)
    }
}

/** Pure lifecycle gate: callers invoke apply only after generation has ended. */
class InferenceLifecycleGate(
    private val cooldownMs: Long = 30_000L,
    private val nowMs: () -> Long,
) {
    private var lastApplied: InferenceProfile? = null
    private var lastAppliedAt = Long.MIN_VALUE
    fun shouldApply(profile: InferenceProfile, generationInFlight: Boolean): Boolean {
        if (generationInFlight) return false
        val previous = lastApplied
        if (previous != null && previous.mode == profile.mode && previous.modelId == profile.modelId && previous.quantization == profile.quantization) return false
        if (lastAppliedAt != Long.MIN_VALUE && nowMs() - lastAppliedAt < cooldownMs) return false
        return true
    }
    fun markApplied(profile: InferenceProfile) { lastApplied = profile; lastAppliedAt = nowMs() }
    fun current(): InferenceProfile? = lastApplied
}
