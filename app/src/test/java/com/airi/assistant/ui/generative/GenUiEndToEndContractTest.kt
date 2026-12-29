package com.airi.assistant.ui.generative

import com.airi.assistant.execution.ExecutionMode
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.privacy.PrivacyGuard
import com.airi.assistant.execution.privacy.SanitizationResult
import com.airi.assistant.execution.PrivacyLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenUiEndToEndContractTest {
    private fun accepted(text: String) = GenerativeUiCompiler.compile(text) != null

    @Test
    fun cloudSystemPromptKeepsTheWholeContract() {
        val contract = GenerativeUiPromptContract.fullText()
        val request = ExecutionRequest(prompt = "compare", systemPrompt = "x ".repeat(5_000) + contract)
        val result = PrivacyGuard.evaluate(request, PrivacyLevel.BALANCED, ExecutionMode.CLOUD_ONLY)
        val sent = (result as SanitizationResult.Allowed).sanitized.systemPrompt
        assertTrue(sent.endsWith(GenerativeUiPromptContract.CONTRACT_CLOSE))
        assertTrue(sent.contains("Hard limits"))
    }

    @Test
    fun localContractStaysSmall() {
        assertTrue(GenerativeUiPromptContract.localText().length < 700)
    }

    @Test
    fun nearMissLocalOutputsAreRepaired() {
        val body = """{"blocks":[{"type":"stat","value":"5"}]}"""
        assertTrue(accepted(GenerativeUiAnswerRepair.normalize("```airi-ui\n$body")))
        val versioned = """{"version":1,"blocks":[{"type":"stat","id":"s","value":"5"}]}"""
        assertTrue(accepted(GenerativeUiAnswerRepair.normalize("intro\n```json\n$versioned\n```")))
        assertTrue(accepted(GenerativeUiAnswerRepair.normalize(versioned)))
    }

    @Test
    fun ordinaryJsonAndCodeAreLeftAlone() {
        val json = "```json\n{\"blocks\":[{\"type\":\"paragraph\"}]}\n```"
        assertEquals(json, GenerativeUiAnswerRepair.normalize(json))
        val code = "```kotlin\nval a = 1\n```"
        assertEquals(code, GenerativeUiAnswerRepair.normalize(code))
    }

    @Test
    fun proseKeepsItsPositionAroundTheSurface() {
        val text = "before\n```airi-ui\n{\"version\":1,\"blocks\":[{\"type\":\"stat\",\"id\":\"s\",\"value\":\"1\"}]}\n```\nafter"
        val compiled = GenerativeUiCompiler.compile(text)!!
        assertEquals("before", compiled.leadingText)
        assertEquals("after", compiled.trailingText)
    }
}
