package com.airi.assistant.device.adapter.native

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.airi.assistant.agent.browser.BrowserNavigationPolicy
import com.airi.assistant.device.runtime.DeviceActionAdapter
import com.airi.assistant.device.runtime.DeviceActionResult
import com.airi.assistant.device.runtime.DeviceActionResultStatus
import com.airi.assistant.device.runtime.PreparedDeviceAction

/** Hands a public web address to the person's browser; AIRI does not control the page. */
class OpenUrlAdapter(private val appContext: Context) : DeviceActionAdapter {
    override val adapterId: String = "native.open_url"
    override val capabilityId: String = "android_intent"

    override fun supports(operation: String): Boolean = operation == "open_url"

    override suspend fun execute(action: PreparedDeviceAction): DeviceActionResult {
        val url = BrowserNavigationPolicy.normalizePublicHttpUrl(action.arguments["url"].orEmpty())
            ?: return DeviceActionResult(
                status = DeviceActionResultStatus.UNSUPPORTED,
                success = false,
                verification = "blocked_url",
                nextStep = "provide_public_url",
                redactedMessage = "Only public HTTP(S) addresses can be opened.",
            )
        return runCatching {
            appContext.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            DeviceActionResult(
                status = DeviceActionResultStatus.USER_HANDOFF_REQUIRED,
                success = false,
                verification = "handoff_started",
                userActionRequired = true,
                nextStep = "continue_in_browser",
                redactedMessage = "The page was handed to the browser.",
            )
        }.getOrElse {
            DeviceActionResult(
                status = DeviceActionResultStatus.OS_RESTRICTED,
                success = false,
                verification = "no_browser_handler",
                nextStep = "install_or_enable_browser",
                redactedMessage = "No application can open this address.",
            )
        }
    }
}
