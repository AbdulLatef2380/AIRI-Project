package com.airi.core.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RemoteComputerAndApprovalsTest {
    private val owner = "owner-1"
    private val now = 2_000_000L
    private val desktopId = "desktop_device_0001"
    private val phoneId = "phone_device_00001"

    private fun session(expiresAt: Long = now + 60_000, last: Long = 0) = RemoteControlSession(
        pairingId = "session-0000000000000009",
        controllerDeviceId = phoneId,
        desktopDeviceId = desktopId,
        expiresAtMillis = expiresAt,
        lastAcceptedSequence = last,
        allowedCommands = setOf(RemoteControlCommandType.SUBMIT_TEXT_REQUEST),
    )

    @Test
    fun textRequestIsPlannedWithTheNextSequence() {
        val plan = RemoteComputerCommandPlanner.submitText(session(last = 4), "  open the report  ", "command-0000000000000001", now)
        val planned = assertIs<RemoteComputerPlan.Planned>(plan)
        assertEquals(5L, planned.command.sequence)
        assertEquals("open the report", planned.command.text)
        assertEquals(5L, planned.nextSession.lastAcceptedSequence)
    }

    @Test
    fun emptyTextIsRefusedBeforeAnythingIsSent() {
        assertIs<RemoteComputerPlan.Refused>(RemoteComputerCommandPlanner.submitText(session(), "   ", "command-0000000000000002", now))
    }

    @Test
    fun expiredSessionIsRefusedByTheSharedPolicy() {
        val plan = RemoteComputerCommandPlanner.submitText(session(expiresAt = now - 1), "hi", "command-0000000000000003", now)
        assertIs<RemoteComputerPlan.Refused>(plan)
    }

    @Test
    fun desktopOnlyAcceptsRequestsForItself() {
        val approvals = DesktopPairingApprovals(desktopId)
        val mine = PairingRequestFlow.open("request-0000000000000011", desktopId, owner, now)
        val other = PairingRequestFlow.open("request-0000000000000012", "desktop_device_0002", owner, now)
        assertTrue(approvals.offer(mine))
        assertTrue(!approvals.offer(other))
        assertEquals(listOf(mine.requestId), approvals.pendingAt(now).map { it.requestId })
    }

    @Test
    fun answeredRequestLeavesThePendingListAndCannotBeAnsweredAgain() {
        val approvals = DesktopPairingApprovals(desktopId)
        val request = PairingRequestFlow.open("request-0000000000000013", desktopId, owner, now)
        approvals.offer(request)
        assertTrue(approvals.answer(request.requestId, approved = true, nowMillis = now).isSuccess)
        assertTrue(approvals.pendingAt(now).isEmpty())
        assertTrue(approvals.answer(request.requestId, approved = false, nowMillis = now).isFailure)
        assertEquals(PairingRequestState.APPROVED, PairingRequestFlow.stateOf(approvals.get(request.requestId)!!, now))
    }

    @Test
    fun unknownRequestCannotBeAnswered() {
        val approvals = DesktopPairingApprovals(desktopId)
        assertTrue(approvals.answer("request-missing-0000001", approved = true, nowMillis = now).isFailure)
    }

    @Test
    fun offeringAKnownRequestDoesNotResetItsDecision() {
        val approvals = DesktopPairingApprovals(desktopId)
        val request = PairingRequestFlow.open("request-0000000000000014", desktopId, owner, now)
        approvals.offer(request)
        approvals.answer(request.requestId, approved = false, nowMillis = now)
        approvals.offer(request)
        assertEquals(PairingRequestState.DENIED, PairingRequestFlow.stateOf(approvals.get(request.requestId)!!, now))
    }
}
