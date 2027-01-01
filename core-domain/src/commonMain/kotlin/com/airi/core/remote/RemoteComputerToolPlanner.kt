package com.airi.core.remote

/** What the chat tool does with one request for the paired AIRI computer. */
sealed interface RemoteComputerToolOutcome {
    /** Send [command] to [desktopDeviceId], then store [nextSession]. */
    data class Ready(
        val desktopDeviceId: String,
        val command: RemoteControlCommand,
        val nextSession: RemoteControlSession,
    ) : RemoteComputerToolOutcome

    /** Nothing is sent; [message] is returned to the model and shown to the person. */
    data class Refused(val message: String) : RemoteComputerToolOutcome
}

/**
 * Chooses the paired computer for a chat request. It filters by owner, requires a live session
 * and a paired desktop, and then applies the same command policy as the computer.
 */
object RemoteComputerToolPlanner {

    private const val NO_PAIRING = "No AIRI computer is paired. Pair one from the AIRI computer settings first."
    private const val EXPIRED = "The pairing with the AIRI computer has expired. Pair it again to continue."

    fun prepare(
        ownerId: String,
        devices: List<RemoteDevice>,
        sessions: List<RemoteControlSession>,
        text: String,
        commandId: String,
        nowMillis: Long,
    ): RemoteComputerToolOutcome {
        fun pairedDesktopOf(session: RemoteControlSession): RemoteDevice? = devices.firstOrNull {
            it.ownerId == ownerId && it.deviceId == session.desktopDeviceId && it.status == RemoteDeviceStatus.PAIRED
        }

        val usable = sessions.filter { !it.revoked && it.expiresAtMillis > nowMillis && pairedDesktopOf(it) != null }
        if (usable.isEmpty()) {
            val hasAnyPairing = sessions.any { pairedDesktopOf(it) != null }
            return RemoteComputerToolOutcome.Refused(if (hasAnyPairing) EXPIRED else NO_PAIRING)
        }

        val live = usable.first()
        val desktop = pairedDesktopOf(live) ?: return RemoteComputerToolOutcome.Refused(NO_PAIRING)
        return when (val plan = RemoteComputerCommandPlanner.submitText(live, text, commandId, nowMillis)) {
            is RemoteComputerPlan.Planned -> RemoteComputerToolOutcome.Ready(desktop.deviceId, plan.command, plan.nextSession)
            is RemoteComputerPlan.Refused -> RemoteComputerToolOutcome.Refused(plan.reason)
        }
    }
}
