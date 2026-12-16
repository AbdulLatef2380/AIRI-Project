package com.airi.assistant.device.runtime

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source contract for the first three Phase 3 native vertical slices. */
class Phase3NativeAdapterContractTest {
    @Test
    fun nativeAdaptersDoNotImportOrFallbackToAccessibility() {
        nativeAdapterFiles().forEach { source ->
            assertFalse(source.contains("AccessibilityCommandBridge"))
            assertFalse(source.contains("AiriAccessibilityService"))
        }
    }

    @Test
    fun effectsThatStartExternalAppsRemainExplicitUserHandoffs() {
        nativeAdapterFiles().forEach { source ->
            assertTrue(source.contains("DeviceActionResultStatus.USER_HANDOFF_REQUIRED"))
            assertTrue(source.contains("success = false"))
            assertTrue(source.contains("userActionRequired = true"))
        }
    }

    @Test
    fun messageAndCalendarAdaptersUseOfficialIntentContracts() {
        val message = source("app/src/main/java/com/airi/assistant/device/adapter/native/MessageDraftAdapter.kt")
        val calendar = source("app/src/main/java/com/airi/assistant/device/adapter/native/CalendarAdapter.kt")
        assertTrue(message.contains("Intent.ACTION_SENDTO"))
        assertTrue(message.contains("sms_body"))
        assertTrue(calendar.contains("Intent.ACTION_INSERT"))
        assertTrue(calendar.contains("CalendarContract.Events.CONTENT_URI"))
    }

    @Test
    fun productionToolPathRoutesAllThreeSlicesThroughTheSharedRuntime() {
        val dispatcher = source("app/src/main/java/com/airi/assistant/agent/loop/tool/ToolDispatcher.kt")
        val loop = source("app/src/main/java/com/airi/assistant/agent/loop/AgentLoop.kt")
        val factory = source("app/src/main/java/com/airi/assistant/ui/viewmodel/ChatExecutionGraphFactory.kt")
        assertTrue(dispatcher.contains("executeNativeDeviceAction"))
        assertTrue(dispatcher.contains("capabilityId = \"android_intent\""))
        assertTrue(dispatcher.contains("capabilityId = \"message_draft\""))
        assertTrue(dispatcher.contains("capabilityId = \"calendar_event\""))
        assertTrue(dispatcher.contains("ServiceLocator.deviceActionRuntime.execute("))
        assertFalse(dispatcher.contains("AccessibilityCommandBridge.launchApp"))
        assertTrue(loop.contains("NATIVE_DEVICE_RUNTIME_TOOLS"))
        assertTrue(loop.contains("userApproved = true"))
        assertTrue(factory.contains("deviceActionRuntime: DeviceActionRuntime"))
    }

    @Test
    fun rolloutRemainsClosedByDefaultAtTheCompositionRoot() {
        val locator = source("app/src/main/java/com/airi/assistant/core/ServiceLocator.kt")
        assertTrue(locator.contains("var deviceActionRuntimeEnabled: Boolean = false"))
        assertTrue(locator.contains("featureEnabled = { deviceActionRuntimeEnabled }"))
    }

    @Test
    fun calendarAdmissionDoesNotDependOnLegacyCalendarRuntime() {
        val admission = source("app/src/main/java/com/airi/assistant/agent/loop/AgentLoopToolAdmission.kt")
        assertTrue(admission.contains("\"calendar_create\" -> hasExecutionContext && hasCalendarRuntime"))
        assertFalse(admission.contains("legacy CalendarCreateRuntime"))
    }

    private fun nativeAdapterFiles(): List<String> = listOf(
        source("app/src/main/java/com/airi/assistant/device/adapter/native/OpenAppAdapter.kt"),
        source("app/src/main/java/com/airi/assistant/device/adapter/native/MessageDraftAdapter.kt"),
        source("app/src/main/java/com/airi/assistant/device/adapter/native/CalendarAdapter.kt"),
    )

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
