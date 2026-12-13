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
    ): Pair<String, String>? =
        if (DistributionProfile.accessibilityAutomationEnabled) {
            AccessibilityCommandBridge.targetFingerprint(toolName, arguments, fallbackPackageName)
        } else null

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
