package com.airi.assistant.domain.customskill

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalInstructionSkillPolicyTest {
    private val valid = mapOf(
        "name" to "Meeting Prep",
        "description" to "Prepare a concise meeting brief from user-provided context.",
        "instructions" to "Ask for meeting topic, participants and duration. Return a structured agenda.",
        "category" to "PRODUCTIVITY",
    )

    @Test
    fun acceptsBoundedInstructionOnlySkillAndTriggerPhrases() {
        assertTrue(LocalInstructionSkillPolicy.isValid(
            valid.getValue("name"), valid.getValue("description"), valid.getValue("instructions"),
            valid.getValue("category"), listOf("prepare meeting", "اجتماع"),
        ))
    }

    @Test
    fun rejectsInvalidLengthsCategoriesAndTriggerMetadata() {
        assertFalse(LocalInstructionSkillPolicy.isValid("ab", valid.getValue("description"), valid.getValue("instructions"), "PRODUCTIVITY", emptyList()))
        assertFalse(LocalInstructionSkillPolicy.isValid(valid.getValue("name"), "short", valid.getValue("instructions"), "PRODUCTIVITY", emptyList()))
        assertFalse(LocalInstructionSkillPolicy.isValid(valid.getValue("name"), valid.getValue("description"), "too short", "PRODUCTIVITY", emptyList()))
        assertFalse(LocalInstructionSkillPolicy.isValid(valid.getValue("name"), valid.getValue("description"), valid.getValue("instructions"), "EXECUTABLE", emptyList()))
        assertFalse(LocalInstructionSkillPolicy.isValid(valid.getValue("name"), valid.getValue("description"), valid.getValue("instructions"), "PRODUCTIVITY", listOf("")))
        assertFalse(LocalInstructionSkillPolicy.isValid(valid.getValue("name"), valid.getValue("description"), valid.getValue("instructions"), "PRODUCTIVITY", List(13) { "trigger" }))
    }
}
