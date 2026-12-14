package com.airi.assistant.ai.adaptive

/**
 * Boundary adapter for the existing LlamaManager/RuntimeSupervisor path.
 * The caller supplies the real generation state and performs the native call
 * on its existing serialized llama dispatcher; this class never starts a loop.
 */
class AdaptiveInferenceCoordinator(
    private val applyAtSafeBoundary: (InferenceProfile) -> Unit,
    nowMs: () -> Long,
    cooldownMs: Long = 30_000L,
) {
    private val gate = InferenceLifecycleGate(cooldownMs, nowMs)

    fun resolveAndApply(
        snapshot: DeviceResourceSnapshot,
        request: InferenceResourceRequest,
        adaptiveEnabled: Boolean,
        mode: AdaptiveMode,
        generationInFlight: Boolean,
    ): InferenceProfile {
        val profile = LocalInferencePolicy.resolve(snapshot, request, adaptiveEnabled, mode)
        if (gate.shouldApply(profile, generationInFlight)) {
            applyAtSafeBoundary(profile)
            gate.markApplied(profile)
        }
        return profile
    }

    fun lastApplied(): InferenceProfile? = gate.current()
}
