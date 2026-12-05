package com.airi.assistant.agent.planning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TypedPlanGraphTest {

    @Test
    fun addNode_rejectsBlankAndDuplicateIdsInsteadOfOverwritingNode() {
        val graph = TypedPlanGraph(goalId = "goal", description = "test")

        assertThrows(IllegalArgumentException::class.java) {
            graph.addNode(GoalNode(id = "", description = "blank", action = "noop"))
        }
        graph.addNode(GoalNode(id = "node", description = "first", action = "noop"))
        assertThrows(IllegalArgumentException::class.java) {
            graph.addNode(GoalNode(id = "node", description = "replacement", action = "noop"))
        }
        assertEquals("first", graph.allNodes().single().description)
    }

    @Test
    fun readyNodes_returnsStableIdentifierOrderForIndependentNodes() {
        val graph = TypedPlanGraph(goalId = "goal", description = "test")
        graph.addNode(GoalNode(id = "node-c", description = "c", action = "noop"))
        graph.addNode(GoalNode(id = "node-a", description = "a", action = "noop"))
        graph.addNode(GoalNode(id = "node-b", description = "b", action = "noop"))

        assertEquals(listOf("node-a", "node-b", "node-c"), graph.readyNodes().map { it.id })
    }

    @Test
    fun tenStepGraphKeepsIndependentNodesMovingWhileStepSevenWaitsAndResumesOnlyThatStep() {
        val graph = TypedPlanGraph(goalId = "goal-10", description = "10-step approval regression")
        for (i in 1..6) graph.addNode(GoalNode("step-$i", "step $i", "action-$i", dependsOn = if (i == 1) emptyList() else listOf("step-${i - 1}")))
        graph.addNode(GoalNode("step-7", "gated step", "device-action", dependsOn = listOf("step-6")))
        graph.addNode(GoalNode("step-8", "independent eight", "action-8"))
        graph.addNode(GoalNode("step-9", "independent nine", "action-9"))
        graph.addNode(GoalNode("step-10", "depends on nine", "action-10", dependsOn = listOf("step-9")))

        for (i in 1..6) {
            graph.markRunning("step-$i")
            graph.markDone("step-$i", "output-$i")
        }
        graph.markRunning("step-7")
        graph.markWaitingApproval("step-7", "User approval required")
        for (id in listOf("step-8", "step-9")) {
            graph.markRunning(id)
            graph.markDone(id, "cached-$id")
        }
        graph.markRunning("step-10")
        graph.markDone("step-10", "cached-step-10")

        assertEquals(listOf("step-7"), graph.awaitingApprovalNodeIds())
        assertEquals(emptyList<String>(), graph.readyNodes().map { it.id })
        assertTrue(graph.resumeApprovedNode("step-7"))
        assertEquals(listOf("step-7"), graph.readyNodes().map { it.id })
        assertEquals("output-6", graph.allNodes().first { it.id == "step-6" }.output)
        assertEquals("cached-step-10", graph.allNodes().first { it.id == "step-10" }.output)
        graph.markRunning("step-7")
        graph.markDone("step-7", "approved-output")
        assertTrue(graph.isComplete())
    }

    @Test
    fun denialNoteAndAlternativeAreTypedAndApplyOnlyToPendingNode() {
        val graph = TypedPlanGraph(goalId = "goal-alt", description = "alternative regression")
        graph.addNode(GoalNode("prior", "prior", "done"))
        graph.addNode(GoalNode("gated", "gated", "blocked", dependsOn = listOf("prior")))
        graph.addNode(GoalNode("independent", "independent", "continue"))
        graph.markRunning("prior")
        graph.markDone("prior", "kept")
        graph.markRunning("gated")
        graph.markWaitingApproval("gated", "approval")
        graph.markRunning("independent")
        graph.markDone("independent", "still done")

        assertTrue(graph.denyApproval("gated", "Do not enter settings", "Use the read-only status page"))
        assertEquals(NodeStatus.ALTERNATIVE_PLANNING, graph.allNodes().first { it.id == "gated" }.status)
        assertEquals("kept", graph.allNodes().first { it.id == "prior" }.output)
        assertTrue(graph.activateAlternative("gated", "open_read_only_status", mapOf("source" to "user_alternative")))
        assertEquals(listOf("gated"), graph.readyNodes().map { it.id })
        val gated = graph.allNodes().first { it.id == "gated" }
        assertEquals("Do not enter settings", gated.activeParams["approval_denial_note"])
        assertEquals("Use the read-only status page", gated.activeParams["approval_alternative"])
        assertEquals("still done", graph.allNodes().first { it.id == "independent" }.output)
    }

    @Test
    fun denialWithNoteSkipsOnlyDependentNodesAndCannotBeResumedAsApproval() {
        val graph = TypedPlanGraph(goalId = "goal-denied", description = "deny and continue regression")
        graph.addNode(GoalNode("gated", "gated", "write", dependsOn = listOf("prior")))
        graph.addNode(GoalNode("prior", "prior", "read"))
        graph.addNode(GoalNode("dependent", "dependent", "follow-up", dependsOn = listOf("gated")))
        graph.addNode(GoalNode("independent", "independent", "status"))
        graph.markRunning("prior")
        graph.markDone("prior", "preserved prior output")
        graph.markRunning("gated")
        graph.markWaitingApproval("gated", "approval required")

        assertTrue(graph.denyApproval("gated", "Do not modify the source", alternative = null))
        assertEquals(NodeStatus.DENIED, graph.allNodes().first { it.id == "gated" }.status)
        assertEquals(NodeStatus.SKIPPED, graph.allNodes().first { it.id == "dependent" }.status)
        assertEquals(listOf("independent"), graph.readyNodes().map { it.id })
        assertEquals("preserved prior output", graph.allNodes().first { it.id == "prior" }.output)
        assertEquals(false, graph.resumeApprovedNode("gated"))
    }

}
