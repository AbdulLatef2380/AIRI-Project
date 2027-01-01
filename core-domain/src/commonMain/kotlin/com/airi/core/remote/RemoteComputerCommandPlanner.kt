package com.airi.core.remote

/** The phone's outcome for one text request to a paired computer. */
sealed interface RemoteComputerPlan {
    /** The command may be sent; [nextSession] is what the phone stores after sending it. */
    data class Planned(
        val command: RemoteControlCommand,
        val nextSession: RemoteControlSession,
    ) : RemoteComputerPlan

    /** A reason the chat can show. Nothing is sent. */
    data class Refused(val reason: String) : RemoteComputerPlan
}

/**
 * Builds a text request for a paired computer using the same [RemoteControlPolicy] the
 * computer applies on receipt, so the phone never sends a command the computer would reject.
 */
object RemoteComputerCommandPlanner {

    fun submitText(
        session: RemoteControlSession,
        text: String,
        commandId: String,
        nowMillis: Long,
    ): RemoteComputerPlan {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return RemoteComputerPlan.Refused("Write the request to send to the AIRI computer.")
        val command = RemoteControlCommand(
            commandId = commandId,
            pairingId = session.pairingId,
            controllerDeviceId = session.controllerDeviceId,
            sequence = session.lastAcceptedSequence + 1,
            issuedAtMillis = nowMillis,
            type = RemoteControlCommandType.SUBMIT_TEXT_REQUEST,
            text = trimmed,
        )
        return when (val decision = RemoteControlPolicy.decide(session, command, nowMillis)) {
            is RemoteControlDecision.Accepted -> RemoteComputerPlan.Planned(command, decision.updatedSession)
            is RemoteControlDecision.Rejected -> RemoteComputerPlan.Refused(decision.reason)
        }
    }
}
