package com.airi.assistant.device.adapter.native

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.airi.assistant.device.runtime.DeviceActionAdapter
import com.airi.assistant.device.runtime.DeviceActionResult
import com.airi.assistant.device.runtime.DeviceActionResultStatus
import com.airi.assistant.device.runtime.PreparedDeviceAction

/**
 * Opens an installed application through the Android launcher contract.
 * Starting the activity only starts a user handoff; it never proves that the
 * requested in-app effect happened, so the adapter deliberately returns
 * USER_HANDOFF_REQUIRED with success=false.
 */
class OpenAppAdapter(private val appContext: Context) : DeviceActionAdapter {
    override val adapterId: String = "native.open_app"
    override val capabilityId: String = "android_intent"

    override fun supports(operation: String): Boolean = operation == "open_app"

    override suspend fun execute(action: PreparedDeviceAction): DeviceActionResult {
        val packageName = action.arguments["package"]?.trim().orEmpty().ifBlank { action.target.trim() }
        if (!PACKAGE_NAME.matches(packageName)) {
            return DeviceActionResult(
                status = DeviceActionResultStatus.UNSUPPORTED,
                success = false,
                verification = "invalid_package_name",
                nextStep = "provide_installed_package",
                redactedMessage = "A valid Android package name is required.",
            )
        }

        val packageManager = appContext.packageManager
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            ?: return DeviceActionResult(
                status = DeviceActionResultStatus.OS_RESTRICTED,
                success = false,
                verification = "no_launcher_handler",
                nextStep = "install_or_enable_application",
                redactedMessage = "No launchable application was found for the requested package.",
            )

        val label = runCatching {
            packageManager.getApplicationInfo(packageName, 0).loadLabel(packageManager).toString()
        }.getOrDefault(packageName)

        return runCatching {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(launchIntent)
            DeviceActionResult(
                status = DeviceActionResultStatus.USER_HANDOFF_REQUIRED,
                success = false,
                verification = "handoff_started",
                evidence = mapOf("package" to packageName, "label" to label.take(128)),
                userActionRequired = true,
                nextStep = "confirm_user_handoff",
                redactedMessage = "The application was opened; complete and confirm the handoff in the application.",
            )
        }.getOrElse {
            DeviceActionResult(
                status = DeviceActionResultStatus.OS_RESTRICTED,
                success = false,
                verification = "start_activity_failed",
                nextStep = "open_application_manually",
                redactedMessage = "Android did not allow the application handoff.",
            )
        }
    }

    private companion object {
        val PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    }
}
