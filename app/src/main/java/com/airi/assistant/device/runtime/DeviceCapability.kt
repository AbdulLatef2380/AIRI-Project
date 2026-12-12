package com.airi.assistant.device.runtime

import java.security.MessageDigest

/** Risk classification is part of the capability contract, never inferred from a tool name. */
enum class DeviceRiskLevel { LOW, MEDIUM, HIGH, CRITICAL }

enum class DeviceApprovalPolicy { NONE, USER_PREVIEW, EXPLICIT_APPROVAL }

enum class DeviceDistributionAvailability { NATIVE, USER_HANDOFF, BOTH, NONE }

enum class DeviceSupportState {
    SUPPORTED_DIRECT,
    SUPPORTED_WITH_PERMISSION,
    USER_HANDOFF_REQUIRED,
    OS_RESTRICTED,
    UNSUPPORTED,
    UNKNOWN,
}

/** Stable, typed declaration of one device capability. */
data class DeviceCapability(
    val capabilityId: String,
    val operations: Set<String>,
    val riskLevel: DeviceRiskLevel,
    val approvalPolicy: DeviceApprovalPolicy,
    val supportsBackground: Boolean,
    val reversible: Boolean,
    val requiredPermissions: Set<String> = emptySet(),
    val distributionAvailability: DeviceDistributionAvailability,
) {
    init {
        require(capabilityId.matches(SAFE_ID)) { "Invalid capabilityId" }
        require(operations.isNotEmpty() && operations.all { it.matches(SAFE_ID) }) { "Invalid operations" }
        require(requiredPermissions.all { it.isNotBlank() }) { "Blank permission" }
    }

    fun supports(operation: String): Boolean = operation in operations

    companion object {
        val SAFE_ID = Regex("^[A-Za-z0-9._:-]{1,128}$")
    }
}

/** Explicit lifecycle projection; no single boolean may stand in for these states. */
data class DeviceCapabilityStatus(
    val registered: Boolean,
    val available: Boolean,
    val enabled: Boolean,
    val authorized: Boolean,
    val approved: Boolean,
    val supportState: DeviceSupportState,
    val reason: String? = null,
    val nextStep: String? = null,
) {
    val readyForExecution: Boolean
        get() = registered && available && enabled && authorized && approved &&
            supportState == DeviceSupportState.SUPPORTED_DIRECT
}

class DeviceCapabilityRegistry(capabilities: Collection<DeviceCapability> = emptyList()) {
    private val entries = LinkedHashMap<String, DeviceCapability>()

    init { capabilities.forEach(::register) }

    @Synchronized fun register(capability: DeviceCapability) {
        check(entries[capability.capabilityId] == null) { "Duplicate capability: ${capability.capabilityId}" }
        entries[capability.capabilityId] = capability
    }

    @Synchronized fun get(capabilityId: String): DeviceCapability? = entries[capabilityId]

    @Synchronized fun snapshot(): List<DeviceCapability> = entries.values.toList()

    @Synchronized fun contains(capabilityId: String): Boolean = entries.containsKey(capabilityId)
}

/** Hashes are stable and cryptographic so approval cannot be rebound to changed arguments. */
internal object DeviceActionHash {
    fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun arguments(arguments: Map<String, String>): String =
        sha256(arguments.toSortedMap().entries.joinToString("\u0000") { "${it.key}=${it.value}" })
}
