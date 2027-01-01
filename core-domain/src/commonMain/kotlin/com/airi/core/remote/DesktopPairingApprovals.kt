package com.airi.core.remote

/**
 * The computer's queue of pairing requests waiting for the person's answer in the confirmation
 * window. It only records answers; the lifecycle rules stay in [PairingRequestFlow].
 */
class DesktopPairingApprovals(private val desktopDeviceId: String) {

    private val requests = LinkedHashMap<String, RemotePairingRequest>()

    /** Adds a request addressed to this computer. A request already known keeps its state. */
    fun offer(request: RemotePairingRequest): Boolean {
        if (request.desktopDeviceId != desktopDeviceId) return false
        if (!requests.containsKey(request.requestId)) requests[request.requestId] = request
        return true
    }

    /** Requests still waiting for the person, in arrival order. Expired ones drop out. */
    fun pendingAt(nowMillis: Long): List<RemotePairingRequest> =
        requests.values.filter { PairingRequestFlow.stateOf(it, nowMillis) == PairingRequestState.AWAITING_DESKTOP }

    /** Records the person's answer from the confirmation window. */
    fun answer(requestId: String, approved: Boolean, nowMillis: Long): Result<RemotePairingRequest> {
        val current = requests[requestId]
            ?: return Result.failure(NoSuchElementException("Unknown pairing request."))
        val decided = PairingRequestFlow.decideOnDesktop(current, approved, nowMillis)
        if (decided.isSuccess) {
            requests[requestId] = decided.getOrThrow()
        }
        return decided
    }

    fun get(requestId: String): RemotePairingRequest? = requests[requestId]
}
