package com.airi.assistant.attachments

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader

/**
 * Privacy redaction that cannot break the file's structure.
 *
 * `PrivacyGuard.redactForStorage` works on raw text. A rule such as `token=<non-space run>` happily swallows the
 * closing quote and brace of compact JSON (`{"note":"token=abc"}`), and the stored file is then invalid, so the
 * format gate rejects an artifact whose only fault was a secret inside a string. For JSON and CSV/TSV the
 * redaction is applied to each string value or cell instead, and the document is written back in valid form.
 * Other formats are returned unchanged and keep the plain-text redaction done by the artifact store.
 */
internal object StructuredRedaction {
    private val gson = GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create()

    fun redact(extension: String, content: String, redactValue: (String) -> String): String = when (extension) {
        "json" -> redactJson(content, redactValue) ?: content
        "csv" -> redactDelimited(content, ',', redactValue) ?: content
        "tsv" -> redactDelimited(content, '\t', redactValue) ?: content
        else -> content
    }

    private fun redactJson(content: String, redactValue: (String) -> String): String? {
        val element = try {
            val reader = JsonReader(StringReader(content))
            val parsed = gson.getAdapter(JsonElement::class.java).read(reader)
            if (reader.peek() != JsonToken.END_DOCUMENT) return null
            parsed
        } catch (error: Exception) {
            return null
        }
        return gson.toJson(redactElement(element, redactValue))
    }

    private fun redactElement(element: JsonElement, redactValue: (String) -> String): JsonElement = when {
        element.isJsonObject -> JsonObject().also { out ->
            element.asJsonObject.entrySet().forEach { (key, value) -> out.add(key, redactElement(value, redactValue)) }
        }
        element.isJsonArray -> JsonArray().also { out -> element.asJsonArray.forEach { out.add(redactElement(it, redactValue)) } }
        element.isJsonPrimitive && element.asJsonPrimitive.isString -> JsonPrimitive(redactValue(element.asString))
        else -> element
    }

    private fun redactDelimited(content: String, delimiter: Char, redactValue: (String) -> String): String? {
        val parsed = DelimitedText.parse(content, delimiter)
        if (parsed.error != null || parsed.rows.isEmpty()) return null
        return DelimitedText.format(parsed.rows.map { row -> row.map(redactValue) }, delimiter)
    }
}
