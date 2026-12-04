package com.airi.assistant.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.filters.LargeTest
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test

@LargeTest
class AiriBaselineProfile {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun startupAndFirstChatSurface() = rule.collect(packageName = "com.airi.assistant") {
        pressHome()
        startActivityAndWait()
        device.wait(Until.hasObject(By.pkg("com.airi.assistant")), 5_000)
        // Exercise the first stable surface without depending on localized text.
        device.waitForIdle()

        // Compose exposes the editor as an EditText in the accessibility tree.
        // This selector is locale-independent and intentionally does not assert
        // provider/model availability, which would make profile collection flaky.
        val editor = device.findObject(By.clazz("android.widget.EditText"))
        if (editor.exists()) {
            editor.click()
            editor.setText("baseline profile send")
            device.pressKeyCode(66) // IME_ACTION_SEND / Enter
        }

        // Cover user bubble/thinking/streaming publication and the lazy message
        // list's scroll path when the backend is available in the test image.
        device.waitForIdle()
        device.wait(Until.findObject(By.pkg("com.airi.assistant")), 2_000)
        device.swipe(540, 1500, 540, 450, 12)
        device.swipe(540, 450, 540, 1500, 12)
    }
}
