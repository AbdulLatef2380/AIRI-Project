package com.airi.core.remote

/**
 * Where a pairing request stands. The only step a person performs on the computer is the
 * desktop confirmation (approve or deny); the phone then completes the pairing.
 */
enum class PairingRequestState {
    /** Waiting for the person to answer the confirmation window on the desktop. */
    AWAITING_DESKTOP,

    /** The desktop approved; the phone may now confirm and pair. */
    APPROVED,

    /** The person declined on the desktop, or the request was withdrawn before approval. */
    DENIED,

    /** The window closed before the request was completed. */
    EXPIRED,

    /** A pairing request that has been revoked after it was used. */
    REVOKED,
}

/** Pure lifecycle rules for one pairing request. Callers persist the returned request. */
object PairingRequestFlow {

    /** A new open request. The window and attempt budget come from [DevicePairingPolicy]. */
    fun open(
        requestId: String,
        desktopDeviceId: String,
        ownerId: String,
        nowMillis: Long,
    ): RemotePairingRequest = RemotePairingRequest(
        requestId = requestId,
        desktopDeviceId = desktopDeviceId,
        ownerId = ownerId,
        createdAtMillis = nowMillis,
        expiresAtMillis = nowMillis + DevicePairingPolicy.MAX_PAIRING_WINDOW_MILLIS,
        remainingAttempts = DevicePairingPolicy.MAX_PAIRING_ATTEMPTS,
    )

    fun stateOf(request: RemotePairingRequest, nowMillis: Long): PairingRequestState = when {
        request.revoked && request.desktopApproved -> PairingRequestState.REVOKED
        request.revoked -> PairingRequestState.DENIED
        nowMillis >= request.expiresAtMillis -> PairingRequestState.EXPIRED
        request.desktopApproved -> PairingRequestState.APPROVED
        else -> PairingRequestState.AWAITING_DESKTOP
    }

    /**
     * The answer from the desktop confirmation window. Only an open request can be decided, and
     * it is decided once: a second answer, or an answer after expiry, is refused.
     */
    fun decideOnDesktop(
        request: RemotePairingRequest,
        approved: Boolean,
        nowMillis: Long,
    ): Result<RemotePairingRequest> {
        val state = stateOf(request, nowMillis)
        if (state != PairingRequestState.AWAITING_DESKTOP) {
            return Result.failure(IllegalStateException("The pairing request is ${state.name} and cannot be decided."))
        }
        return Result.success(
            if (approved) request.copy(desktopApproved = true) else request.copy(revoked = true)
        )
    }

    /**
     * The phone completes the pairing. This only proceeds after the desktop approved, and then
     * the shared [DevicePairingPolicy] applies every remaining check (owner, window, attempts).
     */
    fun confirmOnPhone(
        request: RemotePairingRequest,
        desktop: RemoteDevice,
        controller: RemoteDevice,
        nowMillis: Long,
        sessionId: String,
        sessionExpiresAtMillis: Long,
        allowedCommands: Set<RemoteControlCommandType>,
    ): RemotePairingDecision {
        val state = stateOf(request, nowMillis)
        if (state != PairingRequestState.APPROVED) {
            return RemotePairingDecision.Rejected("The desktop has not approved this request (state ${state.name}).")
        }
        return DevicePairingPolicy.confirm(
            request = request,
            desktop = desktop,
            controller = controller,
            confirmation = RemotePairingConfirmation(
                requestId = request.requestId,
                controllerDeviceId = controller.deviceId,
                authenticatedOwnerId = controller.ownerId,
                nowMillis = nowMillis,
            ),
            sessionId = sessionId,
            sessionExpiresAtMillis = sessionExpiresAtMillis,
            allowedCommands = allowedCommands,
        )
    }
}
