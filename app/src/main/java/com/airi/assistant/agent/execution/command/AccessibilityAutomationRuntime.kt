package com.airi.assistant.agent.execution.command

import com.airi.assistant.core.DistributionProfile

/**
 * Distribution boundary for accessibility automation. Production callers use
 * this façade; the underlying bridge is unreachable from Play at runtime.
 */
object AccessibilityAutomationRuntime {
    private fun unavailable() = CommandResult(false, DistributionProfile.accessibilityDisabledMessage())

    fun targetFingerprint(
        toolName: String,
        arguments: Map<String, String>,
        fallbackPackageName: String,
    ): Pair<String, String>? = when {
        // Torch, alarm and note act on AIRI's own request, not on another app's UI. Binding them
        // to the screen made them impossible to approve wherever Accessibility is disabled.
        toolName in ARGUMENT_BOUND_TOOLS -> fallbackPackageName.takeIf { it.isNotBlank() }?.let { owner ->
            owner to NodeApprovalBinding.fingerprint(
                packageName = owner,
                viewId = toolName,
                text = arguments.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" },
                description = "device-action-target",
                className = "android.app.Action",
            )
        }
        DistributionProfile.accessibilityAutomationEnabled ->
            AccessibilityCommandBridge.targetFingerprint(toolName, arguments, fallbackPackageName)
        else -> null
    }

    private val ARGUMENT_BOUND_TOOLS = setOf("flashlight", "set_alarm", "create_note")

    fun launchApp(appName: String, userApproved: Boolean = false): CommandResult =
        if (DistributionProfile.accessibilityAutomationEnabled) {
            AccessibilityCommandBridge.launchApp(appName, userApproved)
        } else unavailable()

    fun search(query: String): CommandResult =
        if (DistributionProfile.accessibilityAutomationEnabled) AccessibilityCommandBridge.search(query) else unavailable()

    suspend fun click(target: String, userApproved: Boolean = false): CommandResult =
        if (DistributionProfile.accessibilityAutomationEnabled) AccessibilityCommandBridge.click(target, userApproved) else unavailable()

    suspend fun typeText(text: String, userApproved: Boolean = false): CommandResult =
        if (DistributionProfile.accessibilityAutomationEnabled) AccessibilityCommandBridge.typeText(text, userApproved) else unavailable()

    fun performBack(userApproved: Boolean = false): CommandResult =
        if (DistributionProfile.accessibilityAutomationEnabled) AccessibilityCommandBridge.performBack(userApproved) else unavailable()

    fun performHome(): CommandResult =
        if (DistributionProfile.accessibilityAutomationEnabled) AccessibilityCommandBridge.performHome() else unavailable()

    fun performRecents(): CommandResult =
        if (DistributionProfile.accessibilityAutomationEnabled) AccessibilityCommandBridge.performRecents() else unavailable()

    fun scrollUp(): CommandResult =
        if (DistributionProfile.accessibilityAutomationEnabled) AccessibilityCommandBridge.scrollUp() else unavailable()

    fun scrollDown(userApproved: Boolean = false): CommandResult =
        if (DistributionProfile.accessibilityAutomationEnabled) AccessibilityCommandBridge.scrollDown(userApproved) else unavailable()

    fun scrollLeft(): CommandResult =
        if (DistributionProfile.accessibilityAutomationEnabled) AccessibilityCommandBridge.scrollLeft() else unavailable()

    fun scrollRight(): CommandResult =
        if (DistributionProfile.accessibilityAutomationEnabled) AccessibilityCommandBridge.scrollRight() else unavailable()
}
