package com.airi.assistant.execution.modelcenter

/** Result of resolving the Model Center choice against the provider already configured for runtime. */
sealed interface ModelDispatchDecision {
    data class Selected(val model: ProviderModelDescriptor) : ModelDispatchDecision
    data class LegacyFallback(val providerId: String, val modelId: String) : ModelDispatchDecision
    data class Rejected(val reason: Rejection) : ModelDispatchDecision

    enum class Rejection {
        MANUAL_MODEL_MISSING,
        MANUAL_PROVIDER_NOT_ACTIVE,
        MODEL_INCOMPATIBLE,
        NO_FREE_MODEL_AVAILABLE,
        NO_MODEL_WITHIN_PRICE_LIMIT,
    }
}

/**
 * Resolves only against the provider whose endpoint/key is already active. This policy never
 * activates another provider implicitly and never substitutes a different model in MANUAL mode.
 */
object ModelCenterDispatchPolicy {
    fun resolve(
        selection: ModelSelection,
        catalog: List<ProviderModelDescriptor>,
        activeProviderId: String,
        legacyModelId: String,
        constraints: ModelSelectionConstraints,
    ): ModelDispatchDecision {
        val effectiveConstraints = constraints.copy(
            allowPaid = constraints.allowPaid && !selection.strictFree,
            allowUnknownPrice = constraints.allowUnknownPrice && !selection.strictFree,
            maxInputPerMillionUsd = selection.maxInputPerMillionUsd ?: constraints.maxInputPerMillionUsd,
            maxOutputPerMillionUsd = selection.maxOutputPerMillionUsd ?: constraints.maxOutputPerMillionUsd,
        )
        if (selection.mode == ModelSelectionMode.MANUAL) {
            val requested = catalog.firstOrNull {
                it.providerId == selection.providerId && it.modelId == selection.modelId
            } ?: return ModelDispatchDecision.Rejected(ModelDispatchDecision.Rejection.MANUAL_MODEL_MISSING)
            if (!requested.providerId.equals(activeProviderId, ignoreCase = true)) {
                return ModelDispatchDecision.Rejected(ModelDispatchDecision.Rejection.MANUAL_PROVIDER_NOT_ACTIVE)
            }
            if (!requested.matches(effectiveConstraints)) {
                return ModelDispatchDecision.Rejected(ModelDispatchDecision.Rejection.MODEL_INCOMPATIBLE)
            }
            return ModelDispatchDecision.Selected(requested)
        }

        if (activeProviderId.isBlank()) {
            return if (selection.mode == ModelSelectionMode.MANUAL) {
                ModelDispatchDecision.Rejected(ModelDispatchDecision.Rejection.MANUAL_PROVIDER_NOT_ACTIVE)
            } else ModelDispatchDecision.LegacyFallback(activeProviderId, legacyModelId)
        }
        val activeProviderModels = catalog.filter { it.providerId.equals(activeProviderId, ignoreCase = true) }
        val selected = activeProviderModels.select(selection, effectiveConstraints)
        if (selected != null) return ModelDispatchDecision.Selected(selected)
        if (activeProviderModels.isEmpty()) {
            return if (selection.strictFree) {
                ModelDispatchDecision.Rejected(ModelDispatchDecision.Rejection.NO_FREE_MODEL_AVAILABLE)
            } else {
                ModelDispatchDecision.LegacyFallback(activeProviderId, legacyModelId)
            }
        }
        return ModelDispatchDecision.Rejected(
            if (selection.strictFree) ModelDispatchDecision.Rejection.NO_FREE_MODEL_AVAILABLE
            else ModelDispatchDecision.Rejection.NO_MODEL_WITHIN_PRICE_LIMIT,
        )
    }
}
