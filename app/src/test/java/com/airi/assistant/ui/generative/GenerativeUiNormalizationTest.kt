package com.airi.assistant.ui.generative

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerativeUiNormalizationTest {
    private val json = """{"version":1,"blocks":[{"type":"stat","id":"total","value":"7"}]}"""

    @Test fun rawJsonAndJsonFenceBecomeOneCanonicalFence() {
        val raw = GenerativeUiNormalization.normalize(json) as GenerativeUiNormalization.Result.Accepted
        val fenced = GenerativeUiNormalization.normalize("```json\n$json\n```") as GenerativeUiNormalization.Result.Accepted

        assertEquals(GenerativeUiNormalization.SourceFormat.RAW_JSON, raw.value.sourceFormat)
        assertEquals(GenerativeUiNormalization.SourceFormat.JSON_FENCE, fenced.value.sourceFormat)
        assertTrue(raw.value.fencedText.startsWith("```airi-ui\n"))
        assertEquals(raw.value.compiled.document, fenced.value.compiled.document)
    }

    @Test fun providerEnvelopesNormalizeWithoutProviderSpecificRendererCode() {
        val fenced = "```airi-ui\n$json\n```"
        val openAi = JSONObject().put("output_text", fenced).toString()
        val gemini = JSONObject().put(
            "candidates",
            JSONArray().put(
                JSONObject().put(
                    "content",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", fenced))),
                ),
            ),
        ).toString()

        val first = GenerativeUiNormalization.normalize(openAi)
        val second = GenerativeUiNormalization.normalize(gemini)

        val firstValue = (first as GenerativeUiNormalization.Result.Accepted).value
        val secondValue = (second as GenerativeUiNormalization.Result.Accepted).value
        assertEquals(GenerativeUiNormalization.SourceFormat.PROVIDER_ENVELOPE, firstValue.sourceFormat)
        assertEquals(GenerativeUiNormalization.SourceFormat.PROVIDER_ENVELOPE, secondValue.sourceFormat)
        assertEquals(firstValue.compiled.document, secondValue.compiled.document)
    }

    @Test fun invalidSchemaAndPlainTextFallbackAreTyped() {
        val invalid = GenerativeUiNormalization.normalize("""{"version":1,"blocks":[{"type":"unknown","id":"x"}]}""")
        val plain = GenerativeUiNormalization.normalize("ordinary answer")

        assertEquals(GenerativeUiRejectReason.UNKNOWN_BLOCK, (invalid as GenerativeUiNormalization.Result.Rejected).reason)
        assertEquals(GenerativeUiRejectReason.NO_FENCE, (plain as GenerativeUiNormalization.Result.Rejected).reason)
    }
}
