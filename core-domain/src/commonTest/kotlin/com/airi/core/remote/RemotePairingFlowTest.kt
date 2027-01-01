package com.airi.core.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RemotePairingFlowTest {
    private val owner = "owner-1"
    private val now = 1_000_000L
    private val desktopId = "desktop_device_0001"
    private val phoneId = "phone_device_00001"
    private val allowed = setOf(RemoteControlCommandType.SUBMIT_TEXT_REQUEST)

    private fun desktop() = RemoteDevice(
        deviceId = desktopId, ownerId = owner, displayName = "Office PC",
        platform = RemoteDevicePlatform.DESKTOP, createdAtMillis = now, lastSeenAtMillis = now,
        status = RemoteDeviceStatus.PENDING, capabilities = emptySet(),
    )

    private fun phone() = desktop().copy(
        deviceId = phoneId, displayName = "Phone", platform = RemoteDevicePlatform.ANDROID,
    )

    @Test
    fun newRequestWaitsForTheDesktopAndExpiresAfterTheWindow() {
        val request = PairingRequestFlow.open("request-0000000000000001", desktopId, owner, now)
        assertEquals(PairingRequestState.AWAITING_DESKTOP, PairingRequestFlow.stateOf(request, now))
        assertEquals(
            PairingRequestState.EXPIRED,
            PairingRequestFlow.stateOf(request, now + DevicePairingPolicy.MAX_PAIRING_WINDOW_MILLIS),
        )
    }

    @Test
    fun desktopApprovalIsDecidedOnceAndOnlyWhileOpen() {
        val request = PairingRequestFlow.open("request-0000000000000002", desktopId, owner, now)
        val approved = PairingRequestFlow.decideOnDesktop(request, approved = true, nowMillis = now).getOrThrow()
        assertEquals(PairingRequestState.APPROVED, PairingRequestFlow.stateOf(approved, now))
        assertTrue(PairingRequestFlow.decideOnDesktop(approved, approved = false, nowMillis = now).isFailure)

        val expiredAt = now + DevicePairingPolicy.MAX_PAIRING_WINDOW_MILLIS
        assertTrue(PairingRequestFlow.decideOnDesktop(request, approved = true, nowMillis = expiredAt).isFailure)
    }

    @Test
    fun deniedRequestCannotBeConfirmed() {
        val request = PairingRequestFlow.open("request-0000000000000003", desktopId, owner, now)
        val denied = PairingRequestFlow.decideOnDesktop(request, approved = false, nowMillis = now).getOrThrow()
        assertEquals(PairingRequestState.DENIED, PairingRequestFlow.stateOf(denied, now))
        val decision = PairingRequestFlow.confirmOnPhone(
            denied, desktop(), phone(), now, "session-0000000000000001", now + 60_000, allowed,
        )
        assertIs<RemotePairingDecision.Rejected>(decision)
    }

    @Test
    fun phoneCannotPairBeforeTheDesktopApproves() {
        val request = PairingRequestFlow.open("request-0000000000000004", desktopId, owner, now)
        val decision = PairingRequestFlow.confirmOnPhone(
            request, desktop(), phone(), now, "session-0000000000000002", now + 60_000, allowed,
        )
        assertIs<RemotePairingDecision.Rejected>(decision)
    }

    @Test
    fun approvedRequestPairsBothDevicesThroughTheSharedPolicy() {
        val request = PairingRequestFlow.open("request-0000000000000005", desktopId, owner, now)
        val approved = PairingRequestFlow.decideOnDesktop(request, approved = true, nowMillis = now).getOrThrow()
        val decision = PairingRequestFlow.confirmOnPhone(
            approved, desktop(), phone(), now + 1_000, "session-0000000000000003", now + 60_000, allowed,
        )
        val paired = assertIs<RemotePairingDecision.Paired>(decision)
        assertEquals(RemoteDeviceStatus.PAIRED, paired.controller.status)
        assertEquals(RemoteDeviceStatus.PAIRED, paired.desktop.status)
        assertEquals(phoneId, paired.session.controllerDeviceId)
        assertEquals(desktopId, paired.session.desktopDeviceId)
    }

    @Test
    fun registryStoresDevicesPerOwnerAndRevokesThem() {
        val registry = InMemoryDeviceRegistry()
        registry.upsert(desktop())
        assertEquals(desktopId, registry.find(owner, desktopId)?.deviceId)
        assertEquals(null, registry.find("someone-else", desktopId))

        val revoked = registry.revoke(owner, desktopId, now + 5)
        assertEquals(RemoteDeviceStatus.REVOKED, revoked?.status)
        assertEquals(RemoteDeviceStatus.REVOKED, registry.find(owner, desktopId)?.status)
        assertFalse(registry.revoke("someone-else", desktopId, now) != null)
    }
}
