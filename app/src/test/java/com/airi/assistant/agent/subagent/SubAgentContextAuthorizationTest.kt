package com.airi.assistant.agent.subagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubAgentContextAuthorizationTest {
    @Test
    fun childCanOnlyReduceAuthorityAndResources() {
        val parent = SubAgentContext.test().copy(
            grantedPermissions = listOf("native.read", "native.write"),
            allowedTools = listOf("search", "calendar"),
            remainingCloudTokenBudget = 1_000,
            timeoutMs = 10_000,
            nestingDepth = 1,
            actionId = "parent-action",
        )

        val child = parent.child(
            childId = "child-action",
            permissions = listOf("native.read", "forged.permission"),
            tools = listOf("search", "forged.tool"),
            tokenBudget = 2_000,
            childTimeoutMs = 20_000,
        )

        requireNotNull(child)
        assertEquals(listOf("native.read"), child.grantedPermissions)
        assertEquals(listOf("search"), child.allowedTools)
        assertEquals(1_000, child.remainingCloudTokenBudget)
        assertEquals(10_000, child.timeoutMs)
        assertEquals(2, child.nestingDepth)
        assertEquals("parent-action", child.parentId)
        assertEquals("child-action", child.actionId)
    }

    @Test
    fun childIsRejectedAtMaximumDepthOrWithInvalidResources() {
        val atLimit = SubAgentContext.test().copy(nestingDepth = SubAgentContext.MAX_NESTING_DEPTH)
        assertNull(atLimit.child("too-deep"))
        assertNull(SubAgentContext.test().child("bad-budget", tokenBudget = -1))
        assertNull(SubAgentContext.test().child("bad-timeout", childTimeoutMs = 0))
        assertNull(SubAgentContext.test().child("bad-timeout", childTimeoutMs = -2))
    }

    @Test
    fun authorizationRejectsMalformedContext() {
        val agent = SubAgentCapability(
            agentId = "local",
            displayName = "Local",
            description = "test",
            intentKeywords = listOf("test"),
        )
        assertTrue(SubAgentAuthorization.evaluate(agent, SubAgentContext.test()).let { it is SubAgentAuthorization.Decision.Allow })
        assertFalse(SubAgentAuthorization.evaluate(agent, SubAgentContext.test().copy(nestingDepth = -1)).let { it is SubAgentAuthorization.Decision.Allow })
        assertFalse(SubAgentAuthorization.evaluate(agent, SubAgentContext.test().copy(remainingCloudTokenBudget = -1)).let { it is SubAgentAuthorization.Decision.Allow })
        assertFalse(SubAgentAuthorization.evaluate(agent, SubAgentContext.test().copy(timeoutMs = 0)).let { it is SubAgentAuthorization.Decision.Allow })
    }
}
