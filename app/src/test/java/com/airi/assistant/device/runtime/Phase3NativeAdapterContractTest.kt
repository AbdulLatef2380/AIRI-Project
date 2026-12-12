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
