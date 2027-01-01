package com.airi.assistant.agent.loop.tool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSchemaPromptBudgetTest {
    @Test
    fun omitsWholeSchemasAndKeepsOnlyToolsActuallyRendered() {
        val oversized = ToolSchema("oversized_tool", "x".repeat(400))
        val small = ToolSchema("small_tool", "Read a deterministic value")

        val selection = ToolSchemaPromptBudget.select(listOf(oversized, small), maxChars = 180)

        assertEquals(listOf("small_tool"), selection.tools.map { it.name })
        assertTrue(selection.promptBlock.length <= 180)
        assertTrue(selection.promptBlock.contains("small_tool"))
        assertFalse(selection.promptBlock.contains("oversized_tool"))
        assertTrue(selection.omittedCount >= 1)
        assertEquals(listOf("oversized_tool"), selection.omittedToolNames)
        assertTrue(selection.promptBlock.contains("omitted by context budget"))
    }

    @Test
    fun doesNotCutASchemaWhenNoToolFits() {
        val oversized = ToolSchema("oversized_tool", "x".repeat(400))

        val selection = ToolSchemaPromptBudget.select(listOf(oversized), maxChars = 180)

        assertTrue(selection.tools.isEmpty())
        assertTrue(selection.promptBlock.length <= 180)
        assertFalse(selection.promptBlock.contains("oversized_tool"))
        assertEquals(1, selection.omittedCount)
        assertEquals(listOf("oversized_tool"), selection.omittedToolNames)
    }

    @Test
    fun renderedConnectorSchemaIncludesParameterMeaningAndBounds() {
        val schema = ToolSchema(
            name = "connector_github_list_repos",
            description = "List repositories",
            parameters = mapOf("limit" to ToolSchema.Param(
                type = "int",
                description = "Maximum repositories to return",
                required = false,
                minInt = 1,
                maxInt = 100,
            )),
        )

        val block = ToolSchemaPromptBudget.select(listOf(schema), maxChars = 1_000).promptBlock

        assertTrue(block.contains("Maximum repositories to return"))
        assertTrue(block.contains("min=1"))
        assertTrue(block.contains("max=100"))
    }

    @Test
    fun requiredToolIsSelectedBeforeUnrelatedToolAndReportedIfImpossible() {
        val required = ToolSchema("required_tool", "x".repeat(120))
        val unrelated = ToolSchema("unrelated_tool", "small")

        val selection = ToolSchemaPromptBudget.select(
            listOf(unrelated, required),
            maxChars = 400,
            requiredToolNames = setOf("required_tool"),
        )

        assertTrue(selection.requiredButOmittedToolNames.isEmpty())
        assertEquals("required_tool", selection.tools.first().name)
    }

    @Test
    fun requiredToolUsesCompactTruthfulSchemaWhenVerboseSchemaDoesNotFit() {
        val required = ToolSchema(
            name = "generate_document",
            description = "x".repeat(2_000),
            requiredForRequest = true,
        )
        val selection = ToolSchemaPromptBudget.select(
            tools = listOf(required),
            maxChars = 96,
            requiredToolNames = setOf(required.name),
        )

        assertEquals(listOf(required.name), selection.tools.map { it.name })
        assertTrue(selection.promptBlock.contains(required.name))
        assertTrue(selection.requiredButOmittedToolNames.isEmpty())
    }

    @Test
    fun smallWindowKeepsParameterMeaningForRequiredTool() {
        val required = ToolSchema(
            name = "write_note",
            description = "x".repeat(900),
            parameters = mapOf(
                "content" to ToolSchema.Param(type = "string", description = "Full text of the note"),
                "tag" to ToolSchema.Param(type = "string", description = "Optional label", required = false),
            ),
            requiredForRequest = true,
        )
        val block = ToolSchemaPromptBudget.select(
            listOf(required), maxChars = 1_000, requiredToolNames = setOf(required.name),
        ).promptBlock

        assertTrue(block.contains("write_note(content*:string, tag:string)"))
        assertTrue(block.contains("content: Full text of the note"))
    }
}
