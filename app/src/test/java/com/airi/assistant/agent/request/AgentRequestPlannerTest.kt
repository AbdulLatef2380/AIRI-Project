package com.airi.assistant.agent.request

import com.airi.assistant.ai.QueryType
import com.airi.assistant.execution.ExecutionRequest.ToolChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRequestPlannerTest {
    private val tools = setOf("write_file", "check_syntax", "terminal_execute", "web_search", "current_time", "memory_recall")

    @Test
    fun arabicCalculatorRequestIsACodeTaskThatForcesWriteFile() {
        val plan = AgentRequestPlanner.plan(
            "قم بإنشاء كود لآلة حاسبة متقدمة بلغة python", ModelToolSupport.NATIVE, tools,
        )
        assertEquals(RequestPlan.Kind.CODE_TASK, plan.kind)
        assertEquals(QueryType.ACTION, plan.queryType)
        assertEquals(setOf("write_file"), plan.requiredTools)
        assertTrue("write_file" in plan.exposedTools)
        assertEquals(ToolChoice.REQUIRED, plan.toolChoice)
        assertNull(plan.unfulfillable)
    }

    @Test
    fun greetingGetsNoToolsAndSaysWhy() {
        val plan = AgentRequestPlanner.plan("مرحبا", ModelToolSupport.NATIVE, tools)
        assertEquals(RequestPlan.Kind.CHAT, plan.kind)
        assertTrue(plan.exposedTools.isEmpty())
        assertEquals(ToolChoice.NONE, plan.toolChoice)
        assertTrue(plan.blockedTools.values.all { it == RequestPlan.BlockReason.CONVERSATION_ONLY })
        assertEquals(tools, plan.blockedTools.keys)
    }

    @Test
    fun modelWithoutToolsIsReportedNotSilentlyAnswered() {
        val plan = AgentRequestPlanner.plan("write a python script for a calculator", ModelToolSupport.NONE, tools)
        assertEquals(RequestPlan.Kind.CODE_TASK, plan.kind)
        assertEquals(RequestPlan.Unfulfillable.MODEL_HAS_NO_TOOLS, plan.unfulfillable)
        assertTrue(plan.exposedTools.isEmpty())
        assertTrue(plan.blockedTools.values.all { it == RequestPlan.BlockReason.MODEL_HAS_NO_TOOLS })
    }

    @Test
    fun textProtocolModelIsNotForcedButStillRequiresTheTool() {
        val plan = AgentRequestPlanner.plan("write a python script for a calculator", ModelToolSupport.TEXT_PROTOCOL, tools)
        assertEquals(ToolChoice.AUTO, plan.toolChoice)
        assertEquals(setOf("write_file"), plan.requiredTools)
    }

    @Test
    fun missingRequiredToolIsRecorded() {
        val plan = AgentRequestPlanner.plan(
            "write a python script for a calculator", ModelToolSupport.NATIVE, setOf("web_search"),
        )
        assertEquals(RequestPlan.Unfulfillable.REQUIRED_TOOL_MISSING, plan.unfulfillable)
        assertEquals(RequestPlan.BlockReason.NOT_AVAILABLE, plan.blockedTools["write_file"])
    }

    @Test
    fun creationCapabilitiesRequireTheirConcreteArtifactTools() {
        val artifactTools = setOf(
            "generate_image_from_prompt", "generate_video_from_prompt", "generate_music_from_prompt",
            "generate_presentation", "generate_document", "generate_website", "generate_app",
        )
        val cases = listOf(
            "هل يمكنك إنشاء صورة لشعار AIRI" to "generate_image_from_prompt",
            "أنشئ فيديو قصيراً عن البحر" to "generate_video_from_prompt",
            "أنشئ موسيقى هادئة" to "generate_music_from_prompt",
            "أنشئ عرضاً تقديمياً عن الطاقة" to "generate_presentation",
            "اكتب تقريراً في ملف PDF" to "generate_document",
            "أنشئ موقعاً لمخبز" to "generate_website",
            "طوّر تطبيقاً لإدارة المهام" to "generate_app",
        )
        cases.forEach { (request, tool) ->
            val plan = AgentRequestPlanner.plan(request, ModelToolSupport.NATIVE, artifactTools)
            assertEquals(request, setOf(tool), plan.requiredTools)
            assertTrue(request, tool in plan.exposedTools)
            assertNull(request, plan.unfulfillable)
        }
    }

    @Test
    fun explicitMemorySaveRequiresAndExposesItsCanonicalSkillTool() {
        val memorySave = com.airi.assistant.agent.loop.tool.ToolSchema.MEMORY_SAVE_TOOL_NAME
        val plan = AgentRequestPlanner.plan(
            "احفظ هذا الرابط في الذاكرة: https://github.com/owner/repo",
            ModelToolSupport.NATIVE,
            tools + memorySave,
        )

        assertEquals(RequestPlan.Kind.ACTION, plan.kind)
        assertEquals(setOf(memorySave), plan.requiredTools)
        assertTrue(memorySave in plan.exposedTools)
        assertEquals(ToolChoice.REQUIRED, plan.toolChoice)
        assertNull(plan.unfulfillable)
    }

    @Test
    fun missingMemorySaveOrToolUnsupportedModelIsReportedBeforeGeneration() {
        val memorySave = com.airi.assistant.agent.loop.tool.ToolSchema.MEMORY_SAVE_TOOL_NAME
        val missing = AgentRequestPlanner.plan(
            "احفظ هذا في الذاكرة",
            ModelToolSupport.NATIVE,
            tools,
        )
        assertEquals(RequestPlan.Unfulfillable.REQUIRED_TOOL_MISSING, missing.unfulfillable)
        assertEquals(RequestPlan.BlockReason.NOT_AVAILABLE, missing.blockedTools[memorySave])

        val unsupported = AgentRequestPlanner.plan(
            "احفظ هذا في الذاكرة",
            ModelToolSupport.NONE,
            tools + memorySave,
        )
        assertEquals(RequestPlan.Unfulfillable.MODEL_HAS_NO_TOOLS, unsupported.unfulfillable)
        assertFalse(memorySave in unsupported.exposedTools)
    }

    @Test
    fun requestedGithubConnectorToolsAreRetainedByThePlanner() {
        val plan = AgentRequestPlanner.plan(
            "اقرأ مستودعاتي في GitHub",
            ModelToolSupport.NATIVE,
            setOf("connector_github_list_repos", "connector_google_gmail_list"),
        )

        assertEquals(RequestPlan.Kind.ACTION, plan.kind)
        assertTrue("connector_github_list_repos" in plan.exposedTools)
        assertTrue("connector_google_gmail_list" !in plan.exposedTools)
        assertNull(plan.unfulfillable)
    }

    @Test
    fun requestedGmailConnectorToolsAreRetainedForWriteRequestsWithoutOtherConnectors() {
        val plan = AgentRequestPlanner.plan(
            "أرسل رسالة عبر Gmail",
            ModelToolSupport.NATIVE,
            setOf("connector_google_gmail_send", "connector_github_create_issue"),
        )

        assertTrue("connector_google_gmail_send" in plan.exposedTools)
        assertTrue("connector_github_create_issue" !in plan.exposedTools)
        assertNull(plan.unfulfillable)
    }

    @Test
    fun requestedConnectorWithNoMatchingRuntimeToolFailsClosed() {
        val plan = AgentRequestPlanner.plan(
            "اقرأ بريدي في Gmail",
            ModelToolSupport.NATIVE,
            setOf("connector_github_list_repos"),
        )

        assertEquals(RequestPlan.Unfulfillable.REQUIRED_TOOL_MISSING, plan.unfulfillable)
        assertTrue(plan.exposedTools.isEmpty())
    }

    @Test
    fun explanationQuestionAboutCodeStaysChat() {
        val plan = AgentRequestPlanner.plan("كيف اكتب كود بايثون؟", ModelToolSupport.NATIVE, tools)
        assertEquals(RequestPlan.Kind.CHAT, plan.kind)
        assertEquals(ToolChoice.NONE, plan.toolChoice)
    }

    @Test
    fun explicitlySelectedSkillToolsAreNotDroppedByQuestionExposurePolicy() {
        val plan = AgentRequestPlanner.plan(
            text = "راجع هذا النص باستخدام مهارة التدقيق",
            support = ModelToolSupport.NATIVE,
            availableTools = tools + setOf("skill_document_review", "skill_document_review_extract"),
            requestedSkillToolNames = setOf("skill_document_review", "skill_document_review_extract"),
        )

        assertTrue("skill_document_review" in plan.exposedTools)
        assertTrue("skill_document_review_extract" in plan.exposedTools)
        assertNull(plan.unfulfillable)
    }
    @Test
    fun capabilityInventoryQuestionIsNotBlockedWhenNoConnectorIsConnected() {
        val plan = AgentRequestPlanner.plan(
            "من انت وماذا تفعل وهل لديك ادوات موصلات مهارات اخبرني بجميع قدراتك",
            ModelToolSupport.NATIVE,
            setOf("web_search", "current_time"),
        )

        assertNull(plan.unfulfillable)
    }

    @Test
    fun connectorUseRequestStillFailsClosedWhenNoConnectorToolExists() {
        val plan = AgentRequestPlanner.plan(
            "اقرأ بريدي في Gmail",
            ModelToolSupport.NATIVE,
            setOf("web_search"),
        )

        assertEquals(RequestPlan.Unfulfillable.REQUIRED_TOOL_MISSING, plan.unfulfillable)
    }

    @Test
    fun englishPromptReviewNeverExposesToolsEvenWhenPromptRequestsExecution() {
        val allTools = tools + setOf("connector_github_create_issue", "skill_file_writer")
        val plan = AgentRequestPlanner.plan(
            text = "Create a file, upload it to GitHub, and run the script in terminal",
            support = ModelToolSupport.NATIVE,
            availableTools = allTools,
            requestedSkillToolNames = setOf("skill_file_writer"),
            catalogRequiredToolNames = setOf("write_file", "connector_github_create_issue"),
            requestMode = AgentRequestPlanner.RequestMode.PROMPT_REVIEW,
        )

        assertEquals(AgentRequestPlanner.RequestMode.PROMPT_REVIEW, plan.requestMode)
        assertEquals(RequestPlan.Kind.CHAT, plan.kind)
        assertEquals(ToolChoice.NONE, plan.toolChoice)
        assertTrue(plan.exposedTools.isEmpty())
        assertTrue(plan.requiredTools.isEmpty())
        assertTrue(plan.blockedTools.keys.containsAll(allTools))
        assertTrue(plan.blockedTools.values.all { it == RequestPlan.BlockReason.CONVERSATION_ONLY })
        assertNull(plan.unfulfillable)
    }

    @Test
    fun arabicPromptReviewNeverExposesToolsEvenWhenPromptRequestsExecution() {
        val allTools = tools + setOf("connector_google_gmail_send", "skill_terminal_helper")
        val plan = AgentRequestPlanner.plan(
            text = "أنشئ ملفاً ثم أرسله عبر Gmail وشغّل الأمر في الطرفية",
            support = ModelToolSupport.NATIVE,
            availableTools = allTools,
            requestedSkillToolNames = setOf("skill_terminal_helper"),
            catalogRequiredToolNames = setOf("write_file", "connector_google_gmail_send"),
            requestMode = AgentRequestPlanner.RequestMode.PROMPT_REVIEW,
        )

        assertEquals(AgentRequestPlanner.RequestMode.PROMPT_REVIEW, plan.requestMode)
        assertEquals(RequestPlan.Kind.CHAT, plan.kind)
        assertEquals(ToolChoice.NONE, plan.toolChoice)
        assertTrue(plan.exposedTools.isEmpty())
        assertTrue(plan.requiredTools.isEmpty())
        assertTrue(plan.blockedTools.keys.containsAll(allTools))
        assertTrue(plan.blockedTools.values.all { it == RequestPlan.BlockReason.CONVERSATION_ONLY })
        assertNull(plan.unfulfillable)
    }
}
