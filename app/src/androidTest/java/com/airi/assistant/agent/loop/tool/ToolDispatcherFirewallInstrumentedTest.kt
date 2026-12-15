package com.airi.assistant.agent.loop.tool

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.airi.assistant.security.AgentSandbox
import com.airi.assistant.security.ExecutionFirewall
import com.airi.assistant.security.ScopedPermissionRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ToolDispatcherFirewallInstrumentedTest {
    private val context: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun missingPermissionIsRejectedBySandboxBeforeDispatcherRuns() = runBlocking {
        val permissions = ScopedPermissionRegistry()
        val sandbox = AgentSandbox(ExecutionFirewall(permissions), permissions)
        var dispatcherReached = false

        val failure = runCatching {
            sandbox.execute(agentId = "agent_loop") { sandboxContext ->
                sandboxContext.guardTool("current_time")
                dispatcherReached = true
                ToolDispatcher().execute("current_time", emptyMap(), context, agentId = "agent_loop")
            }
        }.exceptionOrNull()

        assertTrue(failure is AgentSandbox.SandboxViolationException)
        assertFalse(dispatcherReached)
    }

    @Test
    fun grantedPermissionPassesSandboxBeforeDispatcherRuns() = runBlocking {
        val permissions = ScopedPermissionRegistry().apply {
            grant("agent_loop", ScopedPermissionRegistry.AgentPermission.READ_DEVICE_INFO)
        }
        val sandbox = AgentSandbox(ExecutionFirewall(permissions), permissions)

        val result = sandbox.execute(agentId = "agent_loop") { sandboxContext ->
            sandboxContext.guardTool("current_time")
            ToolDispatcher().execute("current_time", emptyMap(), context, agentId = "agent_loop")
        }

        assertTrue(result is ToolDispatcher.ToolResult.Success)
    }
}
