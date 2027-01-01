package com.airi.core.remote

/**
 * Text form of paired devices and sessions for storage on the phone. Fields are separated by a
 * unit separator and records by a record separator; any such character inside a value is
 * percent-escaped first, so values round-trip exactly.
 */
object PairedRecordsCodec {

    private const val FIELD = '\u001F'
    private const val RECORD = '\u001E'

    fun encodeDevices(devices: List<RemoteDevice>): String =
        devices.joinToString(RECORD.toString()) { device ->
            listOf(
                device.deviceId,
                device.ownerId,
                device.displayName,
                device.platform.name,
                device.createdAtMillis.toString(),
                device.lastSeenAtMillis.toString(),
                device.status.name,
                device.capabilities.map { it.name }.sorted().joinToString(","),
            ).joinToString(FIELD.toString()) { escape(it) }
        }

    fun decodeDevices(text: String): List<RemoteDevice> {
        if (text.isEmpty()) return emptyList()
        return text.split(RECORD).map { record ->
            val f = record.split(FIELD).map { unescape(it) }
            RemoteDevice(
                deviceId = f[0],
                ownerId = f[1],
                displayName = f[2],
                platform = RemoteDevicePlatform.valueOf(f[3]),
                createdAtMillis = f[4].toLong(),
                lastSeenAtMillis = f[5].toLong(),
                status = RemoteDeviceStatus.valueOf(f[6]),
                capabilities = commands(f[7]),
            )
        }
    }

    fun encodeSessions(sessions: List<RemoteControlSession>): String =
        sessions.joinToString(RECORD.toString()) { session ->
            listOf(
                session.pairingId,
                session.controllerDeviceId,
                session.desktopDeviceId,
                session.expiresAtMillis.toString(),
                session.lastAcceptedSequence.toString(),
                session.allowedCommands.map { it.name }.sorted().joinToString(","),
                session.revoked.toString(),
            ).joinToString(FIELD.toString()) { escape(it) }
        }

    fun decodeSessions(text: String): List<RemoteControlSession> {
        if (text.isEmpty()) return emptyList()
        return text.split(RECORD).map { record ->
            val f = record.split(FIELD).map { unescape(it) }
            RemoteControlSession(
                pairingId = f[0],
                controllerDeviceId = f[1],
                desktopDeviceId = f[2],
                expiresAtMillis = f[3].toLong(),
                lastAcceptedSequence = f[4].toLong(),
                allowedCommands = commands(f[5]),
                revoked = f[6].toBoolean(),
            )
        }
    }

    private fun commands(text: String): Set<RemoteControlCommandType> =
        if (text.isEmpty()) emptySet() else text.split(",").map { RemoteControlCommandType.valueOf(it) }.toSet()

    private fun escape(value: String): String = buildString {
        for (c in value) {
            when (c) {
                '%' -> append("%25")
                '\u001F' -> append("%1F")
                '\u001E' -> append("%1E")
                '\n' -> append("%0A")
                else -> append(c)
            }
        }
    }

    private fun unescape(value: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length) {
                out.append(value.substring(i + 1, i + 3).toInt(16).toChar())
                i += 3
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}
