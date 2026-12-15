package com.airi.assistant.agent.phase1

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 1 source contracts.
 *
 * These tests intentionally describe the current audited boundary. They do not
 * claim that the legacy Accessibility paths have already been migrated; they
 * prevent the background guard and the audited caller inventory from silently
 * regressing before Phase 2 introduces the capability runtime.
 */
class DeviceExecutionPhase1ContractTest {

    @Test
    fun androidAgentIsForegroundOnlyAndRejectsTheDurableBackgroundSentinel() {
        val source = source("app/src/main/java/com/airi/assistant/agent/subagent/impl/AndroidAgent.kt")

        assertTrue(
            "AndroidAgent must not advertise background Accessibility execution",
            source.contains("supportsBackground  = false"),
        )
        assertTrue(
            "AndroidAgent must reject the durable/background timeout sentinel",
            source.contains("if (context.timeoutMs < 0L)"),
        )
        assertTrue(
            "the background rejection must expose a stable error code",
            source.contains("ERROR_BACKGROUND_DEVICE_ACTION_BLOCKED"),
        )
    }

    @Test
    fun approvalRecoveryIsWiredButStillUsesTheAuditedLegacyTargetBinding() {
        val root = repoRoot()
        val chat = source("app/src/main/java/com/airi/assistant/ui/viewmodel/ChatViewModel.kt")
        val approval = source("app/src/main/java/com/airi/assistant/accessibility/DeviceApprovalContinuationRuntime.kt")
        val externalApproval = source("app/src/main/java/com/airi/assistant/agent/loop/ExternalContentApprovalContinuationRuntime.kt")
        val app = source("app/src/main/java/com/airi/assistant/app/AIRIApplication.kt")
        val service = source("app/src/main/java/com/airi/assistant/accessibility/service/AiriAccessibilityService.kt")

        assertTrue("ChatViewModel must request device approval", chat.contains("deviceApprovalContinuationRuntime.requestApprovalResult"))
        assertTrue("approval recovery must be wired at application startup", app.contains("resumeApprovedAfterRecovery()"))
        assertTrue("approval recovery must be wired at Accessibility service startup", service.contains("resumeApprovedAfterRecovery()"))
        assertTrue("Phase 1 must retain evidence of the legacy target binding", approval.contains("AccessibilityAutomationRuntime.targetFingerprint"))
        val deviceGuard = approval.indexOf("executionFirewall.guard(")
        val deviceDispatch = approval.indexOf("ToolDispatcher().execute(", deviceGuard)
        assertTrue("device approval must reauthorize after claim and before dispatch", deviceGuard >= 0 && deviceDispatch > deviceGuard)
        assertTrue("device cancellation must close the claimed continuation before propagation", approval.contains("finishFailure(claimed, approvalId, \"device_action_cancelled_after_claim\")"))
        val externalGuard = externalApproval.indexOf("executionFirewall.guard(")
        val externalDispatch = externalApproval.indexOf("ToolDispatcher().execute(", externalGuard)
        assertTrue("external-content approval must reauthorize before terminal/file dispatch", externalGuard >= 0 && externalDispatch > externalGuard)
        assertTrue("external-content cancellation must close the claimed continuation before propagation", externalApproval.contains("finishFailure(claimed, approvalId, \"external_content_action_cancelled_after_claim\")"))
        assertTrue("Phase 2 runtime must exist as a separate boundary from approval recovery", File(root, "app/src/main/java/com/airi/assistant/device/runtime/DeviceActionRuntime.kt").exists())
    }

    @Test
    fun browserOperatorIsNotClaimedAsAnActiveProductionSubagent() {
        val locator = source("app/src/main/java/com/airi/assistant/core/ServiceLocator.kt")
        val browser = source("app/src/main/java/com/airi/assistant/agent/browser/BrowserUserTakeoverCoordinator.kt")
        val app = source("app/src/main/java/com/airi/assistant/ui/AiriApp.kt")

        assertTrue(
            "ServiceLocator must keep the audited inactive LocalBrowserOperator boundary explicit",
            locator.contains("LocalBrowserOperator REMOVED")
        )
        assertTrue("the browser takeover coordinator must expose pending handoffs", browser.contains("pending"))
        assertTrue("the UI must render the browser handoff state", app.contains("BrowserUserTakeoverCoordinator.pending"))
    }

    @Test
    fun migratedNativeActionsDoNotFallbackToAccessibility() {
        val dispatcher = source("app/src/main/java/com/airi/assistant/agent/loop/tool/ToolDispatcher.kt")
        val router = source("app/src/main/java/com/airi/assistant/agent/execution/command/CommandRouter.kt")
        val engine = source("app/src/main/java/com/airi/assistant/accessibility/execution/AccessibilityExecutionEngine.kt")
        val service = source("app/src/main/java/com/airi/assistant/accessibility/service/AiriAccessibilityService.kt")

        assertTrue("ToolDispatcher must inject the shared device runtime", dispatcher.contains("deviceActionRuntime: DeviceActionRuntime?"))
        assertTrue("open_app must not call the legacy Accessibility launcher", !dispatcher.contains("AccessibilityCommandBridge.launchApp"))
        assertTrue("CommandRouter legacy direct caller must remain documented by the audit", router.contains("AccessibilityAutomationRuntime.launchApp"))
        assertTrue("the LLM-driven engine must remain identifiable as an Accessibility loop", engine.contains("OBSERVE") && engine.contains("PLAN") && engine.contains("EXECUTE"))
        assertTrue("the service must revoke its capability on destroy", service.contains("SubAgentRegistry.revokeCapability(CAPABILITY_ACCESSIBILITY)"))
        assertTrue("Phase 2 runtime must exist without removing the audited legacy inventory", File(repoRoot(), "app/src/main/java/com/airi/assistant/device/runtime/DeviceActionRuntime.kt").exists())
    }

    private fun source(relativePath: String): String = File(repoRoot(), relativePath).readText()

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(8) {
            if (dir != null && File(dir, "app").isDirectory && File(dir, "gradlew").isFile) return dir!!
            dir = dir?.parentFile
        }
        error("Repository root with app/ and gradlew not found")
    }
}
