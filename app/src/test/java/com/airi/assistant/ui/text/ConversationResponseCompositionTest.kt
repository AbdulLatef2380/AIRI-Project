package com.airi.assistant.ui.text

import com.airi.assistant.agent.request.StructuredTaskUnderstanding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationResponseCompositionTest {
    @Test
    fun plainShortQuestionUsesCompactConversationLane() {
        val plan = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(userText = "ما الوقت الآن؟", answerText = "الساعة 10:30")
        )
        assertEquals(ResponseLane.CONVERSATION, plan.lane)
        assertEquals(ResponseDensity.COMPACT, plan.density)
        assertFalse(plan.discloseExecution)
        assertTrue(ResponseSectionKind.ANSWER in plan.sections)
    }

    @Test
    fun comparisonWithRemoteEvidenceGetsTableSourcesAndTrace() {
        val plan = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "قارن بين الخيارين من مصادر بعيدة",
                answerText = "| الخيار | السعر |\n|---|---|\n| A | 10 |",
                evidence = ResponseEvidence(hasRemoteSources = true, hasToolResults = true),
            )
        )
        assertEquals(ResponseLane.COMPARISON, plan.lane)
        assertTrue(ResponseSectionKind.TABLE in plan.sections)
        assertTrue(ResponseSectionKind.SOURCES in plan.sections)
        assertTrue(ResponseSectionKind.TOOL_RESULTS in plan.sections)
        assertTrue(ResponseSectionKind.TRACE in plan.sections)
        assertTrue(plan.discloseUncertainty)
    }

    @Test
    fun comparisonTableDoesNotEnableGenerativeUiWithoutExplicitNativeBlock() {
        val plan = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "قارن بين الخيارين",
                answerText = "| الخيار | النتيجة |\n|---|---|\n| A | أفضل |",
            ),
        )
        assertEquals(ResponseLane.COMPARISON, plan.lane)
        assertFalse(plan.allowGenerativeUi)
    }

    @Test
    fun descriptionTranscriptAndDecodeDoNotTriggerCodeLane() {
        val plan = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "اعرض chart مع description و transcript ثم decode للبيانات",
                answerText = "هذه هي البيانات المعروضة.",
            ),
        )
        assertEquals(ResponseLane.DATA, plan.lane)
        assertFalse(plan.allowGenerativeUi)
    }

    @Test
    fun validNativeUiIsAcceptedEvenWhenRequestAlsoMentionsCode() {
        val plan = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "اكتب code مع stat تفاعلي",
                answerText = """
                    شرح مختصر.
                    ```airi-ui
                    {"version":1,"blocks":[{"type":"stat","id":"result","value":"42"}]}
                    ```
                """.trimIndent(),
            ),
        )
        assertEquals(ResponseLane.CODE, plan.lane)
        assertTrue(plan.allowGenerativeUi)
    }

    @Test
    fun malformedNativeUiIsNotAdmittedByCompositionGate() {
        val plan = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "اعرض نتيجة تفاعلية",
                answerText = "```airi-ui\n{\"version\":1,\"blocks\":[]}\n```",
            ),
        )
        assertFalse(plan.allowGenerativeUi)
    }

    @Test
    fun fileAndAttachmentWorkKeepsArtifactAndAttachmentSections() {
        val plan = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "أنشئ تقريرًا من الملف المرفق",
                answerText = "تم إنشاء التقرير.",
                evidence = ResponseEvidence(hasAttachments = true, hasFiles = true),
            )
        )
        assertEquals(ResponseLane.ARTIFACT, plan.lane)
        assertTrue(ResponseSectionKind.ARTIFACTS in plan.sections)
        assertTrue(ResponseSectionKind.ATTACHMENTS in plan.sections)
        assertTrue(plan.preserveInteractiveState)
    }

    @Test
    fun streamingProjectsOnlyACompleteValidatedGenerativeUiDocument() {
        val partial = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "اعرض مخططًا تفاعليًا",
                answerText = "```airi-ui\n{partial",
                isStreaming = true,
            )
        )
        assertTrue(partial.progressive)
        assertFalse(partial.allowGenerativeUi)
        assertTrue(partial.preserveInteractiveState)

        val complete = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "اعرض مخططًا تفاعليًا",
                answerText = "```airi-ui\n{" +
                    "\"version\":1,\"blocks\":[{\"type\":\"stat\",\"id\":\"s\",\"value\":\"42\"}]}\n```",
                isStreaming = true,
            )
        )
        assertTrue(complete.progressive)
        assertTrue(complete.allowGenerativeUi)
    }

    @Test
    fun mediaAndWorkspaceOutputsUseDistinctDeliveryLanes() {
        val media = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "أنشئ صورة توضيحية",
                answerText = "تم إنشاء الصورة.",
                evidence = ResponseEvidence(hasImages = true),
            )
        )
        val workspace = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "أنشئ لعبة",
                answerText = "تم تجهيز مساحة اللعبة.",
                evidence = ResponseEvidence(hasGame = true),
            )
        )
        assertEquals(ResponseLane.MEDIA, media.lane)
        assertTrue(ResponseSectionKind.MEDIA in media.sections)
        assertEquals(ResponseLane.WORKSPACE, workspace.lane)
        assertTrue(ResponseSectionKind.ACTIONS in workspace.sections)
    }

    @Test
    fun requestToCreateFileDoesNotClaimArtifactWithoutEvidence() {
        val plan = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(userText = "أنشئ تقريرًا", answerText = "سأبدأ الآن")
        )

        assertEquals(ResponseLane.CONVERSATION, plan.lane)
        assertTrue(ResponseSectionKind.ARTIFACTS !in plan.sections)
    }

    @Test
    fun verifiedArtifactEvidenceEnablesArtifactSection() {
        val plan = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "أنشئ تقريرًا",
                answerText = "تم الحفظ",
                evidence = ResponseEvidence(
                    artifactState = ResponseDeliveryState.COMPLETED,
                    artifacts = listOf(ResponseArtifactEvidence("a1", "project", verified = true)),
                ),
            ),
        )

        assertEquals(ResponseLane.ARTIFACT, plan.lane)
        assertTrue(ResponseSectionKind.ARTIFACTS in plan.sections)
    }

    private fun uiAnswer(json: String) = "نتيجة.\n```airi-ui\n$json\n```"

    @Test
    fun interfaceKeysInsideAiriUiDoNotSteerTheLane() {
        val plan = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "لخص لي النتيجة",
                answerText = uiAnswer("""{"version":1,"blocks":[{"type":"stat","id":"route","value":"location bar_chart diagram"}]}"""),
            ),
        )
        assertEquals(ResponseLane.CONVERSATION, plan.lane)
        assertTrue(plan.allowGenerativeUi)
    }

    @Test
    fun arabicCodeWordsMatchAsWholeWordsOnly() {
        fun laneFor(request: String) = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(userText = request, answerText = "حسناً"),
        ).lane
        assertEquals(ResponseLane.CODE, laneFor("اكتب لي الكود"))
        assertEquals(ResponseLane.CODE, laneFor("أحتاج مساعدة في البرمجة"))
        assertEquals(ResponseLane.CODE, laneFor("وضّح كودك"))
        assertFalse(laneFor("ما أسباب الركود الاقتصادي") == ResponseLane.CODE)
        assertFalse(laneFor("هذه رسالة مشفرة") == ResponseLane.CODE)
    }
    @Test
    fun typedTaskUnderstandingCanSelectCodeLaneWithoutReparsingAnswerWording() {
        val plan = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "",
                answerText = "سأراجع النتيجة وأوضحها.",
                taskUnderstanding = StructuredTaskUnderstanding.understand("write a Python program"),
            ),
        )
        assertEquals(ResponseLane.CODE, plan.lane)
    }

    @Test
    fun generativeUiBlockMustBeRegisteredAndCompatibleWithCompositionLane() {
        val unsupported = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "أنشئ كوداً",
                answerText = uiAnswer("""{"version":1,"blocks":[{"type":"route","id":"r","stops":[{"id":"a","label":"Start","location":"A"},{"id":"b","label":"End","location":"B"}]}]}"""),
                taskUnderstanding = StructuredTaskUnderstanding.understand("write code"),
            ),
        )
        assertFalse(unsupported.allowGenerativeUi)

        val compatible = ConversationResponseCompositionPlanner.plan(
            ResponseRequestProfile(
                userText = "قارن بين الخيارين",
                answerText = uiAnswer("""{"version":1,"blocks":[{"type":"table","id":"t","headers":["A","B"],"rows":[["1","2"]]}]}"""),
            ),
        )
        assertTrue(compatible.allowGenerativeUi)
    }

}
