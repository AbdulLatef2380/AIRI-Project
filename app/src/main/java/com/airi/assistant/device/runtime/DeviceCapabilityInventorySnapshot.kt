package com.airi.assistant.device.runtime

import com.airi.assistant.agent.loop.tool.RuntimeCapabilityInventory

/** Discovery projection only: it describes the registry and never authorizes an action. */
object DeviceCapabilityInventorySnapshot {
    fun from(registry: DeviceCapabilityRegistry): RuntimeCapabilityInventory =
        RuntimeCapabilityInventory(
            registry.snapshot().map { capability ->
                RuntimeCapabilityInventory.Entry(
                    id = capability.capabilityId,
                    family = RuntimeCapabilityInventory.Family.OTHER,
                    registered = true,
                    availability = when (capability.distributionAvailability) {
                        DeviceDistributionAvailability.NONE -> RuntimeCapabilityInventory.Availability.UNSUPPORTED
                        else -> RuntimeCapabilityInventory.Availability.READY
                    },
                    inRequestCatalog = false,
                    exposedToAgent = false,
                    admittedToDispatcher = false,
                    requiresApproval = capability.approvalPolicy != DeviceApprovalPolicy.NONE,
                    detail = "Registered device capability; runtime admission is required at invocation.",
                    nextAction = if (capability.approvalPolicy == DeviceApprovalPolicy.NONE) null else "preview_or_approval",
                    dispatcherRoute = "device_action_runtime",
                    source = "DeviceCapabilityRegistry",
                    confidence = "REGISTERED_ONLY",
                    inputContract = "typed:${capability.operations.sorted().joinToString("|")}",
                    outputContract = "DeviceActionResult",
                    riskClass = capability.riskLevel.name,
                )
            },
        )
}
