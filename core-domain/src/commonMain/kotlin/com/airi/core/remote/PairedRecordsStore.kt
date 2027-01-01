package com.airi.core.remote

/**
 * Plain text key-value storage supplied by the platform. On Android this is backed by
 * SharedPreferences; the core keeps no platform types.
 */
interface PairedTextStorage {
    fun read(key: String): String?
    fun write(key: String, value: String)
}

/**
 * Durable copy of paired devices and live sessions. Stored text that cannot be decoded is
 * treated as "no pairing", so a damaged record never grants access.
 */
class PairedRecordsStore(private val storage: PairedTextStorage) {

    fun devices(): List<RemoteDevice> = readOrEmpty(DEVICES_KEY) { PairedRecordsCodec.decodeDevices(it) }

    fun sessions(): List<RemoteControlSession> = readOrEmpty(SESSIONS_KEY) { PairedRecordsCodec.decodeSessions(it) }

    fun saveDevices(devices: List<RemoteDevice>) {
        storage.write(DEVICES_KEY, PairedRecordsCodec.encodeDevices(devices))
    }

    fun saveSessions(sessions: List<RemoteControlSession>) {
        storage.write(SESSIONS_KEY, PairedRecordsCodec.encodeSessions(sessions))
    }

    private fun <T> readOrEmpty(key: String, decode: (String) -> List<T>): List<T> {
        val raw = try {
            storage.read(key)
        } catch (ignored: Throwable) {
            null
        } ?: return emptyList()
        return try {
            decode(raw)
        } catch (ignored: Throwable) {
            emptyList()
        }
    }

    companion object {
        const val DEVICES_KEY = "paired_devices.v1"
        const val SESSIONS_KEY = "paired_sessions.v1"
    }
}
