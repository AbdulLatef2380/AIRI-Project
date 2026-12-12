package com.airi.assistant.device.adapter.native

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.airi.assistant.device.runtime.DeviceActionAdapter
import com.airi.assistant.device.runtime.DeviceActionResult
import com.airi.assistant.device.runtime.DeviceActionResultStatus
import com.airi.assistant.device.runtime.PreparedDeviceAction

/** Prepares a message composer; the receiving app owns final sending. */
class MessageDraftAdapter(private val appContext: Context) : DeviceActionAdapter {
    override val adapterId: String = "native.message_draft"
    override val capabilityId: String = "message_draft"

    override fun supports(operation: String): Boolean = operation == "prepare_message"

    override suspend fun execute(action: PreparedDeviceAction): DeviceActionResult {
        val recipient = action.arguments["recipient"]?.trim().orEmpty()
        val body = action.arguments["body"].orEmpty()
        if (!RECIPIENT.matches(recipient) || body.isBlank() || body.length > MAX_BODY_LENGTH) {
            return DeviceActionResult(
                status = DeviceActionResultStatus.UNSUPPORTED,
                success = false,
                verification = "invalid_message_draft",
                nextStep = "provide_valid_recipient_and_body",
                redactedMessage = "A valid recipient and bounded message body are required.",
            )
        }

        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(recipient)}")).apply {
            putExtra("sms_body", body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(appContext.packageManager) == null) {
            return DeviceActionResult(
                status = DeviceActionResultStatus.OS_RESTRICTED,
                success = false,
                verification = "no_message_handler",
                nextStep = "install_or_enable_message_application",
                redactedMessage = "No compatible message application is available.",
            )
        }

        return runCatching {
            appContext.startActivity(intent)
            DeviceActionResult(
                status = DeviceActionResultStatus.USER_HANDOFF_REQUIRED,
                success = false,
                verification = "composer_opened",
                evidence = mapOf("recipient" to recipient.take(128), "body_chars" to body.length.toString()),
                userActionRequired = true,
                nextStep = "review_and_send_in_message_application",
                redactedMessage = "The message draft was prepared; review it and send it in the message application.",
            )
        }.getOrElse {
            DeviceActionResult(
                status = DeviceActionResultStatus.OS_RESTRICTED,
                success = false,
                verification = "message_composer_failed",
                nextStep = "open_message_application_manually",
                redactedMessage = "Android did not allow the message composer handoff.",
            )
        }
    }

    private companion object {
        const val MAX_BODY_LENGTH = 4_000
        val RECIPIENT = Regex("^[+0-9][0-9 ()-]{2,31}$")
    }
}
