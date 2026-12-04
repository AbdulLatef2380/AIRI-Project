package com.airi.assistant.ui.viewmodel

import com.airi.assistant.agent.request.AgentRequestPlanner
import com.airi.assistant.agent.request.ModelToolSupport
import com.airi.assistant.agent.request.StructuredTaskUnderstanding
import com.airi.assistant.ui.text.ConversationResponseCompositionPlanner
import com.airi.assistant.ui.text.CurrentTurnContextResolver
import com.airi.assistant.ui.text.ResponseLane
import com.airi.assistant.ui.text.ResponseRequestProfile
import com.airi.assistant.ui.text.ResponseSectionKind
import com.airi.assistant.ui.text.ResponseTurnMessageEvidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestPlanMessageBindingTest {
    @Test
    fun exactRequestPlanUnderstandingIsBoundToItsRoomMessageAndReachesCompositionPlanner() {
        val plan = AgentRequestPlanner.plan(
            text = "Create a Python program then run tests",
            support = ModelToolSupport.NATIVE,
            availableTools = emptySet(),
        )
        val original = listOf(
            ChatMessage(id = 41L, isUser = true, text = "old simple question"),
            ChatMessage(id = 42L, isUser = true, text = "Create a Python program then run tests"),
            ChatMessage(id = 43L, isUser = false, text = "I will prepare it."),
        )

        val bound = bindRequestPlanUnderstanding(original, userMessageId = 42L, requestPlan = plan)
        val context = CurrentTurnContextResolver.resolve(
            bound.map { message ->
                ResponseTurnMessageEvidence(
                    id = message.id,
                    isUser = message.isUser,
                    text = message.text,
                    taskUnderstanding = message.taskUnderstanding,
                )
            },
            assistantMessageId = 43L,
        )
        val composition = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "",
                answerText = "I will prepare it.",
                taskUnderstanding = context.taskUnderstanding,
            ),
        )

        assertFalse(original === bound)
        assertEquals(null, original[1].taskUnderstanding)
        assertSame(plan.understanding, bound[1].taskUnderstanding)
        assertEquals(null, bound[0].taskUnderstanding)
        assertSame(plan.understanding, context.taskUnderstanding)
        assertEquals(StructuredTaskUnderstanding.TaskType.MULTI_STEP, context.taskUnderstanding?.taskType)
        assertEquals(ResponseLane.CODE, composition.lane)
    }

    @Test
    fun simpleQuestionAndHistoricalMessagesKeepSafeFallbackBehavior() {
        val plan = AgentRequestPlanner.plan("What time is it?", ModelToolSupport.NATIVE, emptySet())
        val messages = listOf(
            ChatMessage(id = 7L, isUser = true, text = "What time is it?"),
            ChatMessage(id = 8L, isUser = false, text = "It is noon."),
        )
        val bound = bindRequestPlanUnderstanding(messages, userMessageId = 7L, requestPlan = plan)
        val context = CurrentTurnContextResolver.resolve(
            bound.map { ResponseTurnMessageEvidence(it.id, it.isUser, it.text, taskUnderstanding = it.taskUnderstanding) },
            assistantMessageId = 8L,
        )
        val simpleComposition = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile("", "It is noon.", taskUnderstanding = context.taskUnderstanding),
        )
        val legacy = CurrentTurnContextResolver.resolve(
            listOf(
                ResponseTurnMessageEvidence(1, true, "write a Python program"),
                ResponseTurnMessageEvidence(2, false, "old answer"),
                ResponseTurnMessageEvidence(3, true, "What time is it?"),
                ResponseTurnMessageEvidence(4, false, "It is noon."),
            ),
            assistantMessageId = 4L,
        )

        assertEquals(StructuredTaskUnderstanding.TaskType.QUESTION, context.taskUnderstanding?.taskType)
        assertEquals(ResponseLane.CONVERSATION, simpleComposition.lane)
        assertEquals(StructuredTaskUnderstanding.TaskType.QUESTION, legacy.taskUnderstanding?.taskType)
    }

    @Test
    fun bindingDoesNotAttachUnderstandingToAssistantOrWrongRoomMessage() {
        val plan = AgentRequestPlanner.plan("What time is it?", ModelToolSupport.NATIVE, emptySet())
        val messages = listOf(
            ChatMessage(id = 7L, isUser = true, text = "What time is it?"),
            ChatMessage(id = 8L, isUser = false, text = "response"),
        )

        val wrongId = bindRequestPlanUnderstanding(messages, userMessageId = 99L, requestPlan = plan)
        val assistantId = bindRequestPlanUnderstanding(messages, userMessageId = 8L, requestPlan = plan)

        assertTrue(wrongId.all { it.taskUnderstanding == null })
        assertFalse(assistantId.any { it.taskUnderstanding != null })
    }

    @Test
    fun answerTextAloneCannotClaimCompletedArtifactWithoutEvidence() {
        val plan = AgentRequestPlanner.plan(
            "create a Python file then run tests",
            ModelToolSupport.NATIVE,
            emptySet(),
        )
        val composition = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "",
                answerText = "The file was created successfully and all tests passed.",
                taskUnderstanding = plan.understanding,
            ),
        )

        assertFalse(composition.evidence.hasVerifiedArtifacts)
        assertFalse(ResponseSectionKind.ARTIFACTS in composition.sections)
    }
}
