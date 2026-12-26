package com.airi.assistant.computer.session

import com.airi.assistant.core.ExecutionTraceGateway
import com.airi.assistant.ui.activity.ActivityCategory

/** Process-wide session. Trace events carry phase names only, never screen content. */
object ComputerUseSessions {
    val shared = ComputerUseSession(
        trace = { sessionId, phase ->
            ExecutionTraceGateway.emitExecution(
                executionId = sessionId,
                actionId = "computer_use",
                phase = phase,
                message = "Computer use: $phase",
                category = ActivityCategory.SYSTEM,
                machineTag = "computer_use:$phase",
            )
        },
    )
}
