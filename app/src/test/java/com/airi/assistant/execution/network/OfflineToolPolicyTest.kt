package com.airi.assistant.execution.network

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineToolPolicyTest {

    @Test fun networkToolsAreRefusedWhenOffline() {
        OfflineToolPolicy.NETWORK_TOOLS.forEach { tool ->
            val refusal = OfflineToolPolicy.refusalFor(tool, online = false)
            assertTrue("$tool should be refused offline", refusal != null && refusal.contains(tool))
            assertTrue("refusal must tell the model not to retry", refusal!!.contains("Do not retry"))
        }
    }

    @Test fun networkToolsRunWhenOnline() {
        OfflineToolPolicy.NETWORK_TOOLS.forEach { tool ->
            assertNull(tool, OfflineToolPolicy.refusalFor(tool, online = true))
        }
    }

    @Test fun eachRefusalOffersAConcreteAlternative() {
        assertTrue(OfflineToolPolicy.refusalFor("web_search", online = false)!!.contains("memory_recall"))
        assertTrue(OfflineToolPolicy.refusalFor("fetch_url", online = false)!!.contains("paste"))
        assertTrue(OfflineToolPolicy.refusalFor("browser_agent", online = false)!!.contains("connection is back"))
    }

    @Test fun localToolsAlwaysRunOffline() {
        listOf("current_time", "memory_recall", "read_file", "write_file").forEach { tool ->
            assertNull(tool, OfflineToolPolicy.refusalFor(tool, online = false))
        }
    }
}
