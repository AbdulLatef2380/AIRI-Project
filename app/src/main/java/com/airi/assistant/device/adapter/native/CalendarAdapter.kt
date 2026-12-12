package com.airi.assistant.device.adapter.native

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import com.airi.assistant.device.runtime.DeviceActionAdapter
import com.airi.assistant.device.runtime.DeviceActionResult
import com.airi.assistant.device.runtime.DeviceActionResultStatus
import com.airi.assistant.device.runtime.PreparedDeviceAction

/** Opens the system calendar insert flow; only the calendar application can confirm creation. */
class CalendarAdapter(private val appContext: Context) : DeviceActionAdapter {
    override val adapterId: String = "native.calendar_event"
    override val capabilityId: String = "calendar_event"

    override fun supports(operation: String): Boolean = operation == "create_event"

    override suspend fun execute(action: PreparedDeviceAction): DeviceActionResult {
        val title = action.arguments["title"]?.trim().orEmpty()
        val startMs = action.arguments["start_ms"]?.toLongOrNull()
        val endMs = action.arguments["end_ms"]?.toLongOrNull()
        val calendarId = action.arguments["calendar_id"]?.toLongOrNull()
        if (title.isBlank() || title.length > 256 || startMs == null || startMs <= 0L ||
            endMs == null || endMs <= startMs || (action.arguments.containsKey("calendar_id") && calendarId == null)
        ) {
            return DeviceActionResult(
                status = DeviceActionResultStatus.UNSUPPORTED,
                success = false,
                verification = "invalid_calendar_event",
                nextStep = "provide_title_start_and_end",
                redactedMessage = "A valid title and time range are required for the calendar draft.",
            )
        }

        val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
            putExtra(CalendarContract.Events.TITLE, title)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
            action.arguments["description"]?.takeIf { it.isNotBlank() }?.let {
                putExtra(CalendarContract.Events.DESCRIPTION, it.take(4_000))
            }
            action.arguments["location"]?.takeIf { it.isNotBlank() }?.let {
                putExtra(CalendarContract.Events.EVENT_LOCATION, it.take(512))
            }
            calendarId?.let { putExtra(CalendarContract.Events.CALENDAR_ID, it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(appContext.packageManager) == null) {
            return DeviceActionResult(
                status = DeviceActionResultStatus.OS_RESTRICTED,
                success = false,
                verification = "no_calendar_handler",
                nextStep = "install_or_enable_calendar_application",
                redactedMessage = "No compatible calendar application is available.",
            )
        }

        return runCatching {
            appContext.startActivity(intent)
            DeviceActionResult(
                status = DeviceActionResultStatus.USER_HANDOFF_REQUIRED,
                success = false,
                verification = "calendar_insert_form_opened",
                evidence = mapOf("title" to title.take(128), "start_ms" to startMs.toString(), "end_ms" to endMs.toString()),
                userActionRequired = true,
                nextStep = "review_save_and_confirm_calendar_event",
                redactedMessage = "The calendar event form was opened; review and save it in the calendar application.",
            )
        }.getOrElse {
            DeviceActionResult(
                status = DeviceActionResultStatus.OS_RESTRICTED,
                success = false,
                verification = "calendar_insert_failed",
                nextStep = "open_calendar_application_manually",
                redactedMessage = "Android did not allow the calendar handoff.",
            )
        }
    }
}
