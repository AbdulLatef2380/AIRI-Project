package com.airi.assistant.execution.modelcenter

/** Result of resolving the Model Center choice against the discovered provider catalog. */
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
 * MANUAL is exact and never substitutes a different provider or model. AUTO evaluates the full
 * discovered catalog; the resulting provider/model identity is carried to the runtime adapter.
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
            if (!requested.matches(effectiveConstraints)) {
                return ModelDispatchDecision.Rejected(ModelDispatchDecision.Rejection.MODEL_INCOMPATIBLE)
            }
            return ModelDispatchDecision.Selected(requested)
        }

        if (catalog.isEmpty()) {
            return ModelDispatchDecision.LegacyFallback(activeProviderId, legacyModelId)
        }
        val activeProviderModels = catalog.filter { it.providerId == activeProviderId }
        // Preserve the configured provider when its catalog is present. If it is
        // absent, a strict/free request explicitly permits selection from another
        // discovered provider; otherwise keep the established legacy model route.
        val candidateCatalog = when {
            activeProviderModels.isNotEmpty() -> activeProviderModels
            selection.strictFree || selection.maxInputPerMillionUsd != null ||
                selection.maxOutputPerMillionUsd != null -> catalog
            else -> return ModelDispatchDecision.LegacyFallback(activeProviderId, legacyModelId)
        }
        val selected = candidateCatalog.select(selection, effectiveConstraints)
        if (selected != null) return ModelDispatchDecision.Selected(selected)
        return ModelDispatchDecision.Rejected(
            if (selection.strictFree) ModelDispatchDecision.Rejection.NO_FREE_MODEL_AVAILABLE
            else ModelDispatchDecision.Rejection.NO_MODEL_WITHIN_PRICE_LIMIT,
        )
    }
}
