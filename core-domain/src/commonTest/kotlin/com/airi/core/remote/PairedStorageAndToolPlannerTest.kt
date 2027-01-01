package com.airi.core.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PairedStorageAndToolPlannerTest {

    private val desktop = RemoteDevice(
        deviceId = "desk-1",
        ownerId = "owner",
        displayName = "Studio 100%\u001E PC\n",
        platform = RemoteDevicePlatform.DESKTOP,
        createdAtMillis = 1,
        lastSeenAtMillis = 2,
        status = RemoteDeviceStatus.PAIRED,
        capabilities = setOf(RemoteControlCommandType.SUBMIT_TEXT_REQUEST, RemoteControlCommandType.REQUEST_STATUS),
    )

    private val session = RemoteControlSession(
        pairingId = "pair\u001F1",
        controllerDeviceId = "phone-1",
        desktopDeviceId = "desk-1",
        expiresAtMillis = 10_000,
        lastAcceptedSequence = 4,
        allowedCommands = setOf(RemoteControlCommandType.SUBMIT_TEXT_REQUEST),
    )

    @Test
    fun devicesRoundTripWithReservedCharacters() {
        val text = PairedRecordsCodec.encodeDevices(listOf(desktop))
        assertEquals(listOf(desktop), PairedRecordsCodec.decodeDevices(text))
    }

    @Test
    fun sessionsRoundTripWithReservedCharacters() {
        val second = session.copy(pairingId = "100%25", revoked = true, allowedCommands = emptySet())
        val text = PairedRecordsCodec.encodeSessions(listOf(session, second))
        assertEquals(listOf(session, second), PairedRecordsCodec.decodeSessions(text))
    }

    @Test
    fun emptyTextDecodesToNoRecords() {
        assertEquals(emptyList<RemoteDevice>(), PairedRecordsCodec.decodeDevices(""))
        assertEquals(emptyList<RemoteControlSession>(), PairedRecordsCodec.decodeSessions(""))
    }

    @Test
    fun noPairingWhenNothingIsStored() {
        val outcome = RemoteComputerToolPlanner.prepare("owner", emptyList(), emptyList(), "hi", "c1", 100)
        val refused = assertIs<RemoteComputerToolOutcome.Refused>(outcome)
        assertTrue(refused.message.startsWith("No AIRI computer is paired"))
    }

    @Test
    fun expiredPairingIsReportedAsExpired() {
        val outcome = RemoteComputerToolPlanner.prepare("owner", listOf(desktop), listOf(session), "hi", "c1", 10_000)
        val refused = assertIs<RemoteComputerToolOutcome.Refused>(outcome)
        assertTrue(refused.message.startsWith("The pairing with the AIRI computer has expired"))
    }

    @Test
    fun desktopOwnedByAnotherAccountIsNotUsed() {
        val outcome = RemoteComputerToolPlanner.prepare("someone-else", listOf(desktop), listOf(session), "hi", "c1", 100)
        val refused = assertIs<RemoteComputerToolOutcome.Refused>(outcome)
        assertTrue(refused.message.startsWith("No AIRI computer is paired"))
    }

    @Test
    fun unpairedDesktopIsNotUsed() {
        val revokedDesktop = desktop.copy(status = RemoteDeviceStatus.REVOKED)
        val outcome = RemoteComputerToolPlanner.prepare("owner", listOf(revokedDesktop), listOf(session), "hi", "c1", 100)
        assertIs<RemoteComputerToolOutcome.Refused>(outcome)
    }

    @Test
    fun revokedSessionIsSkippedForALiveOne() {
        val revoked = session.copy(pairingId = "old", revoked = true)
        val outcome = RemoteComputerToolPlanner.prepare("owner", listOf(desktop), listOf(revoked, session), "go", "c2", 100)
        val ready = assertIs<RemoteComputerToolOutcome.Ready>(outcome)
        assertEquals("pair\u001F1", ready.command.pairingId)
    }

    @Test
    fun readyCommandIsTrimmedSequencedAndAdvancesSession() {
        val outcome = RemoteComputerToolPlanner.prepare("owner", listOf(desktop), listOf(session), "  open notes  ", "c3", 100)
        val ready = assertIs<RemoteComputerToolOutcome.Ready>(outcome)
        assertEquals("desk-1", ready.desktopDeviceId)
        assertEquals("open notes", ready.command.text)
        assertEquals(5L, ready.command.sequence)
        assertEquals(RemoteControlCommandType.SUBMIT_TEXT_REQUEST, ready.command.type)
        assertEquals(5L, ready.nextSession.lastAcceptedSequence)
    }

    @Test
    fun blankRequestIsRefusedBeforeAnythingIsSent() {
        val outcome = RemoteComputerToolPlanner.prepare("owner", listOf(desktop), listOf(session), "   ", "c4", 100)
        assertIs<RemoteComputerToolOutcome.Refused>(outcome)
    }

    @Test
    fun sessionWithoutTextPermissionIsRefused() {
        val readOnly = session.copy(allowedCommands = setOf(RemoteControlCommandType.REQUEST_STATUS))
        val outcome = RemoteComputerToolPlanner.prepare("owner", listOf(desktop), listOf(readOnly), "hi", "c5", 100)
        assertIs<RemoteComputerToolOutcome.Refused>(outcome)
    }
}
