package com.airi.assistant.ai.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialSkillLibraryIntegrityTest {
    @Test
    fun officialCatalogHasUniqueExecutableEntriesAndCompleteMetadata() {
        val entries = OfficialSkillLibrary.ALL
        val ids = entries.map { it.manifest.id }

        assertTrue("The built-in catalog must contain the requested real skill batches", entries.size >= 60)
        assertEquals("Official skill IDs must be unique", ids.size, ids.toSet().size)
        assertFalse(ids.any { it.isBlank() })
        entries.forEach { entry ->
            val manifest = entry.manifest
            assertEquals(manifest.id, manifest.id.trim())
            assertTrue(manifest.name.isNotBlank())
            assertTrue(manifest.displayName.isNotBlank())
            assertTrue(manifest.description.isNotBlank())
            assertTrue(manifest.version.matches(Regex("^\\d+\\.\\d+\\.\\d+.*$")))
            assertTrue(manifest.inputSchema.isNotEmpty())
            assertTrue(manifest.outputSchema.isNotEmpty())
            assertTrue(manifest.instructions.isNotBlank())
            assertTrue(manifest.examples.isNotEmpty())
            assertTrue(manifest.limitations.isNotEmpty())
            assertTrue(entry.factory != null)
        }
    }

    @Test
    fun requestedPhaseFiveBatchesAreRegisteredInTheCanonicalCatalog() {
        val ids = OfficialSkillLibrary.ids.toSet()
        assertTrue(ids.contains("document_reader"))
        assertTrue(ids.contains("file_manager"))
        assertTrue(ids.contains("task_planner"))
        assertTrue(ids.contains("meeting_agenda"))
        assertTrue(ids.contains("memory_manager"))
        assertTrue(ids.contains("requirements_extractor"))
        assertTrue(ids.contains("fact_checker"))
        assertTrue(ids.contains("test_strategy"))
    }

    @Test
    fun documentAndProductivityExecutionContractsAreRegistered() {
        val entries = OfficialSkillLibrary.ALL.associateBy { it.manifest.id }
        listOf("pdf_analysis", "ocr_analysis", "meeting_summarizer", "checklist_generator", "daily_task_organizer", "email_drafter", "reminder_planning")
            .forEach { assertTrue("Missing catalog entry: $it", entries.containsKey(it)) }
        val reminder = entries.getValue("reminder_planning").manifest
        assertTrue(reminder.requiresConfirmation)
        val reminderParams = reminder.tools.flatMap { it.parameters.keys }.toSet()
        assertTrue(reminderParams.containsAll(setOf("input", "confirmed", "message")))
        assertTrue(entries.getValue("ocr_analysis").manifest.tools.flatMap { it.parameters.keys }.contains("language"))
    }

    @Test
    fun skillCreatorRequiresApprovalAndOnlyAdvertisesInstructionSkillFields() {
        val manifest = OfficialSkillLibrary.manifestFor("skill_creator")
        assertTrue(manifest != null)
        assertTrue(manifest!!.requiresConfirmation)
        assertEquals(SkillRiskLevel.HIGH, manifest.riskLevel)
        val definition = manifest.tools.single { it.name == "create_skill" }
        assertTrue(definition.parameters.keys.containsAll(setOf("name", "description", "instructions", "category", "trigger_phrases")))
        assertTrue(definition.parameters.keys.none { it.contains("endpoint", ignoreCase = true) || it.contains("code", ignoreCase = true) })
        val procedure = SkillCatalog.find("skill_creator")?.body.orEmpty()
        assertTrue(procedure.contains("ask permission before starting authoring"))
        assertTrue(procedure.contains("explicitly asks to save it"))
        assertTrue(procedure.contains("never represent it as adding code execution"))
    }
}
