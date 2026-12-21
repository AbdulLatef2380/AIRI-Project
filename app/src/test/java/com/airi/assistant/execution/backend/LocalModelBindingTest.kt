package com.airi.assistant.execution.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalModelBindingTest {
    @Test fun matchingIdIsAllowed() = assertNull(LocalModelBinding.violation("m1", "m1", "agent_loop"))

    @Test fun differentLoadedModelIsRejected() =
        assertEquals(LocalModelBinding.MISMATCH, LocalModelBinding.violation("m1", "m2", "agent_loop"))

    @Test fun blankRequestedIdIsRejectedForUserFacingPaths() {
        assertEquals(LocalModelBinding.MISSING_BINDING, LocalModelBinding.violation("", "m1", "agent_loop"))
        assertEquals(LocalModelBinding.MISSING_BINDING, LocalModelBinding.violation("", "m1", "genui_repair"))
    }

    @Test fun blankRequestedIdStaysAllowedForInternalPlanners() =
        assertNull(LocalModelBinding.violation("", "m1", "accessibility_planner"))
}
