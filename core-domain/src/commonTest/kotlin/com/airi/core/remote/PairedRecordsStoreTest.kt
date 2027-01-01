package com.airi.core.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PairedRecordsStoreTest {

    private class MapStorage : PairedTextStorage {
        val values = mutableMapOf<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            values[key] = value
        }
    }

    private val device = RemoteDevice(
        deviceId = "desk-1",
        ownerId = "owner",
        displayName = "Desk 50%",
        platform = RemoteDevicePlatform.DESKTOP,
        createdAtMillis = 1,
        lastSeenAtMillis = 2,
        status = RemoteDeviceStatus.PAIRED,
        capabilities = setOf(RemoteControlCommandType.SUBMIT_TEXT_REQUEST),
    )

    private val session = RemoteControlSession(
        pairingId = "pair-1",
        controllerDeviceId = "phone-1",
        desktopDeviceId = "desk-1",
        expiresAtMillis = 9_000,
        allowedCommands = setOf(RemoteControlCommandType.SUBMIT_TEXT_REQUEST),
    )

    @Test
    fun savedDevicesAndSessionsAreReadBack() {
        val storage = MapStorage()
        val store = PairedRecordsStore(storage)
        store.saveDevices(listOf(device))
        store.saveSessions(listOf(session))

        val reopened = PairedRecordsStore(storage)
        assertEquals(listOf(device), reopened.devices())
        assertEquals(listOf(session), reopened.sessions())
    }

    @Test
    fun missingRecordsMeanNoPairing() {
        val store = PairedRecordsStore(MapStorage())
        assertEquals(emptyList<RemoteDevice>(), store.devices())
        assertEquals(emptyList<RemoteControlSession>(), store.sessions())
    }

    @Test
    fun damagedRecordsAreIgnoredInsteadOfGrantingAccess() {
        val storage = MapStorage()
        storage.values[PairedRecordsStore.SESSIONS_KEY] = "not\u001Fa\u001Frecord"
        storage.values[PairedRecordsStore.DEVICES_KEY] = "x\u001Fy"
        val store = PairedRecordsStore(storage)
        assertTrue(store.sessions().isEmpty())
        assertTrue(store.devices().isEmpty())
    }

    @Test
    fun readFailureMeansNoPairing() {
        val failing = object : PairedTextStorage {
            override fun read(key: String): String? = throw IllegalStateException("storage unavailable")
            override fun write(key: String, value: String) = Unit
        }
        assertEquals(emptyList<RemoteDevice>(), PairedRecordsStore(failing).devices())
    }
}
