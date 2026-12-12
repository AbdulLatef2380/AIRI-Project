package com.airi.assistant.connector.local

import com.airi.assistant.agent.browser.BrowserNavigationPolicy
import com.airi.assistant.device.runtime.DeviceCapabilityRegistry
import com.airi.assistant.device.runtime.DeviceCapabilityStatus
import com.airi.assistant.device.runtime.DeviceDistributionAvailability
import com.airi.assistant.device.runtime.DeviceSupportState

/** Device actions are admitted by capability identity; legacy callers retain explicit handoff results. */
object DeviceActionPolicy {
    sealed class Decision {
        data object Allowed : Decision()
        data class RequiresUserTakeover(val reason: String) : Decision()
        data class Blocked(val reason: String) : Decision()
    }

    data class CapabilityDecision(
        val capabilityId: String,
        val operation: String,
        val status: DeviceCapabilityStatus,
        val decision: Decision,
    )

    fun evaluateCapability(
        registry: DeviceCapabilityRegistry,
        capabilityId: String,
        operation: String,
        authorized: Boolean,
        enabled: Boolean = true,
    ): CapabilityDecision {
        val capability = registry.get(capabilityId)
        if (capability == null) return CapabilityDecision(
            capabilityId, operation,
            DeviceCapabilityStatus(false, false, enabled, authorized, false, DeviceSupportState.UNKNOWN, "unknown_capability", "register_capability"),
            Decision.Blocked("Unknown device capability"),
        )
        if (!capability.supports(operation)) return CapabilityDecision(
            capabilityId, operation,
            DeviceCapabilityStatus(true, true, enabled, authorized, false, DeviceSupportState.UNSUPPORTED, "unsupported_operation", "choose_supported_operation"),
            Decision.Blocked("Operation is not registered for this capability"),
        )
        if (!enabled) return CapabilityDecision(
            capabilityId, operation,
            DeviceCapabilityStatus(true, true, false, authorized, false, DeviceSupportState.UNKNOWN, "disabled", "enable_capability"),
            Decision.Blocked("Device capability is disabled"),
        )
        if (!authorized) return CapabilityDecision(
            capabilityId, operation,
            DeviceCapabilityStatus(true, true, true, false, false, DeviceSupportState.SUPPORTED_WITH_PERMISSION, "permission_required", "grant_permission"),
            Decision.Blocked("Device permission is required"),
        )
        if (capability.distributionAvailability == DeviceDistributionAvailability.NONE) return CapabilityDecision(
            capabilityId, operation,
            DeviceCapabilityStatus(true, false, enabled, authorized, false, DeviceSupportState.UNSUPPORTED, "unsupported", "choose_supported_capability"),
            Decision.Blocked("This capability has no supported distribution"),
        )
        val handoff = capability.distributionAvailability == DeviceDistributionAvailability.USER_HANDOFF
        return CapabilityDecision(
            capabilityId, operation,
            DeviceCapabilityStatus(
                true, true, true, true, false,
                if (handoff) DeviceSupportState.USER_HANDOFF_REQUIRED else DeviceSupportState.SUPPORTED_DIRECT,
                if (handoff) "user_handoff_required" else null,
                if (handoff) "complete_user_handoff" else null,
            ),
            if (handoff) Decision.RequiresUserTakeover("This device action must be completed by the user") else Decision.Allowed,
        )
    }

    /** Compatibility boundary for connector implementations not yet migrated to DeviceActionRuntime. */
    fun evaluate(action: String, url: String? = null): Decision = when (action) {
        "list_apps", "find_app" -> Decision.Allowed
        "open_app" -> Decision.RequiresUserTakeover(
            "Opening another app transfers control outside AIRI and must be initiated by the user",
        )
        "open_settings" -> Decision.RequiresUserTakeover(
            "Opening device settings transfers control outside AIRI and must be initiated by the user",
        )
        "open_url" -> when (val browser = BrowserNavigationPolicy.evaluate(url.orEmpty(), BrowserNavigationPolicy.Operation.OPEN_EXTERNAL)) {
            is BrowserNavigationPolicy.Decision.RequiresUserTakeover -> Decision.RequiresUserTakeover(browser.reason)
            is BrowserNavigationPolicy.Decision.Blocked -> Decision.Blocked(browser.reason)
            else -> Decision.Blocked("Opening the URL is not permitted by the navigation policy")
        }
        else -> Decision.Blocked("Unknown device action")
    }
}
