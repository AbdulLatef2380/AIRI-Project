package com.airi.assistant.agent.loop.tool

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.airi.assistant.security.ExecutionFirewall
import com.airi.assistant.security.ScopedPermissionRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ToolDispatcherFirewallInstrumentedTest {
    private val context: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun missingFirewallRejectsBeforeAnyToolExecution() = runBlocking {
        val result = ToolDispatcher().execute("current_time", emptyMap(), context)
        assertEquals(ToolErrorCodes.PERMISSION_DENIED, (result as ToolDispatcher.ToolResult.Error).code)
    }

    @Test
    fun firewallDenialRejectsBeforeAnyToolExecution() = runBlocking {
        val result = ToolDispatcher(executionFirewall = ExecutionFirewall(ScopedPermissionRegistry()))
            .execute("current_time", emptyMap(), context, agentId = "agent_loop")
        assertEquals(ToolErrorCodes.PERMISSION_DENIED, (result as ToolDispatcher.ToolResult.Error).code)
    }
}
