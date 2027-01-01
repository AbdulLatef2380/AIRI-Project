package com.airi.assistant.execution.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionPolicyTest {

    @Test fun onlinePromptLineSaysOnlineAndNamesInternetTools() {
        val line = ConnectionPolicy.promptLine(online = true)
        assertTrue(line.contains("CONNECTION: online"))
        OfflineToolPolicy.NETWORK_TOOLS.forEach { assertTrue(it, line.contains(it)) }
        assertFalse(line.contains("cannot run now"))
    }

    @Test fun offlinePromptLineTellsModelNotToInventLiveResults() {
        val line = ConnectionPolicy.promptLine(online = false)
        assertTrue(line.contains("CONNECTION: offline"))
        assertTrue(line.contains("cannot run now"))
        assertTrue(line.contains("Never invent live results"))
    }

    @Test fun webPagesAreRefusedOfflineOnly() {
        assertNull(ConnectionPolicy.webPageRefusal(online = true))
        val refusal = ConnectionPolicy.webPageRefusal(online = false)
        assertTrue(refusal != null && refusal.contains("cannot load a web page"))
    }

    @Test fun remoteComputerIsAllowedOnlineAndRefusedOffline() {
        assertNull(ConnectionPolicy.remoteComputerRefusal(online = true))
        val refusal = ConnectionPolicy.remoteComputerRefusal(online = false)
        assertTrue(refusal != null && refusal.contains("No internet connection"))
    }
}
