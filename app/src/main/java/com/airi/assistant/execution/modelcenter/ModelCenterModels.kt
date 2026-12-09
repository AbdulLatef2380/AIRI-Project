package com.airi.assistant.execution.modelcenter

import com.airi.assistant.execution.CloudProvider

/** A credential reference only; it never contains a secret value. */
data class ProviderConnection(
    val providerId: String,
    val provider: CloudProvider,
    val endpoint: String,
    val credentialRef: String,
    val status: ConnectionStatus = ConnectionStatus.NOT_CONFIGURED,
    val lastValidatedAt: Long? = null,
    val lastError: DiscoveryFailure? = null,
    val isCached: Boolean = false,
)

enum class ConnectionStatus { NOT_CONFIGURED, VALIDATING, VALID, INVALID, DEGRADED }

enum class ModelCapability { CHAT, VISION, TOOLS, JSON, LONG_CONTEXT, AUDIO_INPUT, IMAGE_OUTPUT }

enum class ModelLifecycle { ACTIVE, DEPRECATED, RETIRED, UNKNOWN }
enum class ModelAvailability { AVAILABLE, UNAVAILABLE, UNKNOWN }
enum class PriceStatus { FREE, PAID, UNKNOWN }
enum class ModelSelectionMode { AUTO, MANUAL }

data class ModelPricing(
    val status: PriceStatus = PriceStatus.UNKNOWN,
    val inputPerMillionUsd: Double? = null,
    val outputPerMillionUsd: Double? = null,
    val sourceUrl: String? = null,
    val observedAt: Long? = null,
) {
    init {
        require(inputPerMillionUsd == null || inputPerMillionUsd >= 0.0)
        require(outputPerMillionUsd == null || outputPerMillionUsd >= 0.0)
        require(status != PriceStatus.FREE || (sourceUrl != null && inputPerMillionUsd != null && outputPerMillionUsd != null))
    }
}

data class ProviderModelDescriptor(
    val identity: String,
    val providerId: String,
    val provider: CloudProvider,
    val modelId: String,
    val displayName: String,
    val capabilities: Set<ModelCapability> = setOf(ModelCapability.CHAT),
    /** Capabilities explicitly evidenced by the provider response or a trusted local contract. */
    val verifiedCapabilities: Set<ModelCapability> = setOf(ModelCapability.CHAT),
    val contextTokens: Int? = null,
    val pricing: ModelPricing = ModelPricing(),
    val lifecycle: ModelLifecycle = ModelLifecycle.UNKNOWN,
    val availability: ModelAvailability = ModelAvailability.UNKNOWN,
    val discoveredAt: Long,
    val source: CatalogSource,
) {
    init {
        require(identity == "$providerId:$modelId")
        require(providerId.isNotBlank() && modelId.isNotBlank())
    }
}

enum class CatalogSource { PROVIDER_API, OPENROUTER_API, CUSTOM_ENDPOINT, MIGRATED }

data class ModelSelection(
    val mode: ModelSelectionMode = ModelSelectionMode.AUTO,
    val providerId: String? = null,
    val modelId: String? = null,
    val strictFree: Boolean = false,
    val maxInputPerMillionUsd: Double? = null,
    val maxOutputPerMillionUsd: Double? = null,
)

data class ModelSelectionConstraints(
    val requiredCapabilities: Set<ModelCapability> = setOf(ModelCapability.CHAT),
    val allowPaid: Boolean = true,
    val allowUnknownPrice: Boolean = true,
    val maxInputPerMillionUsd: Double? = null,
    val maxOutputPerMillionUsd: Double? = null,
    val requireAvailable: Boolean = true,
    val requireVerifiedCapabilities: Boolean = false,
)

sealed interface DiscoveryResult {
    data class Success(
        val models: List<ProviderModelDescriptor>,
        val connection: ProviderConnection,
        val fromCache: Boolean = false,
    ) : DiscoveryResult
    data class Failure(val connection: ProviderConnection, val failure: DiscoveryFailure) : DiscoveryResult
}

enum class DiscoveryFailureKind { INITIALIZATION, INVALID_KEY, FORBIDDEN, RATE_LIMITED, TIMEOUT, NETWORK, PARSE, SERVER, UNSUPPORTED }

data class DiscoveryFailure(
    val kind: DiscoveryFailureKind,
    val httpCode: Int? = null,
    val safeMessage: String,
)

fun ProviderModelDescriptor.matches(constraints: ModelSelectionConstraints): Boolean {
    if (constraints.requireAvailable && availability != ModelAvailability.AVAILABLE) return false
    if (!capabilities.containsAll(constraints.requiredCapabilities)) return false
    if (constraints.requireVerifiedCapabilities && !verifiedCapabilities.containsAll(constraints.requiredCapabilities)) return false
    if (!constraints.allowPaid && pricing.status == PriceStatus.PAID) return false
    if (!constraints.allowUnknownPrice && pricing.status == PriceStatus.UNKNOWN) return false
    val input = pricing.inputPerMillionUsd
    val output = pricing.outputPerMillionUsd
    if (constraints.maxInputPerMillionUsd != null && (input == null || input > constraints.maxInputPerMillionUsd)) return false
    if (constraints.maxOutputPerMillionUsd != null && (output == null || output > constraints.maxOutputPerMillionUsd)) return false
    return true
}

fun List<ProviderModelDescriptor>.select(selection: ModelSelection, constraints: ModelSelectionConstraints): ProviderModelDescriptor? {
    val effectiveConstraints = constraints.copy(
        allowPaid = constraints.allowPaid && !selection.strictFree,
        allowUnknownPrice = constraints.allowUnknownPrice && !selection.strictFree,
        maxInputPerMillionUsd = selection.maxInputPerMillionUsd ?: constraints.maxInputPerMillionUsd,
        maxOutputPerMillionUsd = selection.maxOutputPerMillionUsd ?: constraints.maxOutputPerMillionUsd,
    )
    val eligible = filter { it.matches(effectiveConstraints) }
    if (selection.mode == ModelSelectionMode.MANUAL) {
        return eligible.firstOrNull {
            it.providerId == selection.providerId && it.modelId == selection.modelId
        }
    }
    return eligible.sortedWith(
        compareBy<ProviderModelDescriptor> { it.pricing.status != PriceStatus.FREE }
            .thenByDescending { ModelCapability.TOOLS in it.capabilities }
            .thenByDescending { it.contextTokens ?: 0 }
            .thenBy { it.identity }
    ).firstOrNull()
}
