package com.airi.assistant.ui.generative

import com.airi.assistant.ui.text.ResponseLane
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerativeUiComponentCatalogTest {
    @Test
    fun everyWireIdHasExactlyOneTypedSpecAndBlockClass() {
        val specs = GenerativeUiComponentCatalog.specs
        assertEquals(GenerativeUiComponentId.entries.map { it.wireId }, GenerativeUiComponentCatalog.wireIds)
        assertEquals(GenerativeUiComponentCatalog.wireIds.size, specs.size)
        specs.forEach { spec ->
            assertEquals(1, spec.schemaVersion)
            assertNotNull(GenerativeUiComponentCatalog.find(spec.id.wireId))
            assertNotNull(GenerativeUiComponentCatalog.find(spec.id))
            assertTrue(spec.supportedLanes.isNotEmpty())
            assertTrue(spec.layoutCapabilities.isNotEmpty())
            assertTrue(spec.dataConstraints.isNotBlank())
        }
        assertEquals(specs.size, specs.map { it.blockClass }.distinct().size)
    }

    @Test
    fun providerSchemaUsesTheCatalogIds() {
        val schema = GenerativeUiStructuredOutput.SPEC.schemaJson
        GenerativeUiComponentCatalog.wireIds.forEach { id ->
            assertTrue("provider schema missing $id", schema.contains("\"$id\""))
        }
    }

    @Test
    fun everyCompilerComponentCanBeResolvedBackToItsCatalogEntry() {
        val examples = listOf(
            """{"type":"stat","id":"s","value":"1"}""",
            """{"type":"bar_chart","id":"b","labels":["A"],"values":[1]}""",
            """{"type":"line_chart","id":"l","labels":["A"],"values":[1]}""",
            """{"type":"pie_chart","id":"p","labels":["A"],"values":[1]}""",
            """{"type":"image","id":"i","alt":"image","source":"https://example.com/a.png"}""",
            """{"type":"cards","id":"c","items":[{"id":"ci","title":"X","body":"B"}]}""",
            """{"type":"tabs","id":"t","items":[{"id":"ti","label":"X","body":"B"}]}""",
            """{"type":"timeline","id":"tl","items":[{"id":"tli","label":"X"}]}""",
            """{"type":"diagram","id":"d","nodes":[{"id":"di","label":"X"}],"edges":[]}""",
            """{"type":"form","id":"f","fields":[{"id":"fi","label":"X"}]}""",
            """{"type":"actions","id":"a","options":[{"id":"ai","label":"X","prompt":"Do X"}]}""",
            """{"type":"route","id":"r","stops":[{"id":"ri","label":"X","location":"X"},{"id":"rj","label":"Y","location":"Y"}]}""",
            """{"type":"table","id":"tb","headers":["A","B"],"rows":[["1","2"]]}""",
            """{"type":"checklist","id":"cl","items":[{"id":"chi","label":"X"}]}""",
            """{"type":"rating","id":"ra","label":"Rate"}""",
            """{"type":"approval","id":"ap","approvalId":"approval-1","taskId":"task-1","executionId":"execution-1","runId":"run-1","stepId":"step-1","actionId":"action-1","phase":"WAITING","expiresAt":1700000000000,"approveActionId":"approve-1","denyActionId":"deny-1","denyWithNoteActionId":"deny-note-1","alternativeActionId":"alternative-1"}""",
            """{"type":"diff_viewer","id":"diff","beforeArtifactId":"a1","afterArtifactId":"a2"}""",
            """{"type":"data_workspace","id":"data","artifactId":"a1","format":"csv"}""",
            """{"type":"calculator","id":"ca","inputs":[{"id":"n","label":"N","min":0,"max":10}],"outputs":[{"id":"r","label":"R","expression":"n*2"}]}""",
            """{"type":"sandbox","id":"sb","html":"<b>x</b>"}""",
            """{"type":"badges","id":"bd","items":[{"id":"bdi","label":"New","tone":"positive"}]}""",
            """{"type":"link_card","id":"lk","label":"Docs","url":"https://example.com/docs"}""",
            """{"type":"columns","id":"co","items":[{"id":"c1","title":"A"},{"id":"c2","title":"B","points":["x"]}]}""",
        )
        val compiledIds = examples.map { example ->
            val document = GenerativeUiCompiler.compile(
                "```airi-ui\n{\"version\":1,\"blocks\":[$example]}\n```",
            )?.document
            assertNotNull("catalog fixture must compile: $example", document)
            val block = document!!.blocks.single()
            GenerativeUiComponentCatalog.find(block)?.id?.wireId
        }.toSet()
        assertEquals(GenerativeUiComponentCatalog.wireIds.toSet(), compiledIds)
    }

    @Test
    fun actionsRequireReviewedPolicyAndStateIsNeverImplicitlyDurable() {
        val actionIds = setOf(GenerativeUiComponentId.ACTIONS, GenerativeUiComponentId.CARDS, GenerativeUiComponentId.FORM, GenerativeUiComponentId.RATING)
        actionIds.forEach { id ->
            assertEquals(GenerativeUiInteractionPolicy.REVIEWED_ACTION, GenerativeUiComponentCatalog.find(id).interactionPolicy)
        }
        assertEquals(GenerativeUiStatePolicy.PERSISTENCE_CANDIDATE, GenerativeUiComponentCatalog.find(GenerativeUiComponentId.FORM).statePolicy)
        assertEquals(GenerativeUiStatePolicy.PERSISTENCE_CANDIDATE, GenerativeUiComponentCatalog.find(GenerativeUiComponentId.CHECKLIST).statePolicy)
        assertEquals(
            setOf(GenerativeUiComponentId.FORM, GenerativeUiComponentId.CHECKLIST),
            GenerativeUiComponentCatalog.specs
                .filter { it.statePolicy == GenerativeUiStatePolicy.PERSISTENCE_CANDIDATE }
                .map { it.id }
                .toSet(),
        )
        assertTrue(ResponseLane.CODE !in GenerativeUiComponentCatalog.find(GenerativeUiComponentId.ROUTE).supportedLanes)
    }
}
