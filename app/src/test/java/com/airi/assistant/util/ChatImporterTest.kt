package com.airi.assistant.util

import com.airi.assistant.memory.entity.ArtifactMessagePart
import com.airi.assistant.memory.entity.ChatMessagePartsCodec
import com.airi.assistant.ui.viewmodel.ChatMessage
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatImporterTest {
    @Test
    fun preservesMetadataOnlyMessageWithoutText() {
        val attachmentJson = """[{"schema_version":2,"id":"att-1","uid":"uid-1","file_name":"image.png","kind":"IMAGE","display_name":"image.png","mime_type":"image/png","size_bytes":12}]"""
        val partsJson = ChatMessagePartsCodec.encode(
            listOf(ArtifactMessagePart("part-1", 0, "artifact-1", "report.pdf", "application/pdf")),
        )
        val raw = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("role", "user")
                addProperty("content", "")
                addProperty("attachmentJson", attachmentJson)
                addProperty("partsJson", partsJson)
            })
        }.toString()

        val imported = ChatImporter.parse(raw)

        assertEquals(1, imported.size)
        assertEquals("", imported.single().content)
        assertEquals(attachmentJson, imported.single().attachmentJson)
        assertEquals(partsJson, imported.single().partsJson)
    }

    @Test
    fun preservesStructuredPartsWithoutTextOrAttachmentManifest() {
        val partsJson = ChatMessagePartsCodec.encode(
            listOf(ArtifactMessagePart("part-1", 0, "artifact-1", "report.pdf", "application/pdf")),
        )
        val raw = """[{"role":"assistant","content":"","partsJson":${com.google.gson.Gson().toJson(partsJson)}}]"""

        val imported = ChatImporter.parse(raw)

        assertEquals(1, imported.size)
        assertEquals("assistant", imported.single().role)
        assertEquals(partsJson, imported.single().partsJson)
        assertEquals(null, imported.single().attachmentJson)
    }

    @Test
    fun skipsBlankMessageOnlyWhenNoValidPartsOrAttachmentMetadataExist() {
        val raw = """[
            {"role":"assistant","content":"","partsJson":"{bad"},
            {"role":"assistant","content":"","attachmentJson":"not-json"}
        ]"""

        assertTrue(ChatImporter.parse(raw).isEmpty())
    }

    @Test
    fun retainsTextWhenOptionalMetadataIsMalformed() {
        val raw = """[{"role":"assistant","content":"hello","partsJson":"{bad","attachmentJson":"bad"}]"""

        val imported = ChatImporter.parse(raw)

        assertEquals(1, imported.size)
        assertEquals("hello", imported.single().content)
        assertEquals(null, imported.single().partsJson)
        assertEquals(null, imported.single().attachmentJson)
    }

    @Test
    fun regularJsonExportPreservesMetadataWithoutEmbeddingFileBytes() {
        val attachmentJson = """[{"file_name":"image.png","kind":"IMAGE"}]"""
        val partsJson = ChatMessagePartsCodec.encode(
            listOf(ArtifactMessagePart("part-1", 0, "artifact-1", "report.pdf", "application/pdf")),
        )
        val exported = ChatExporter.buildJson(
            listOf(
                ChatMessage(
                    text = "",
                    isUser = true,
                    attachmentJson = attachmentJson,
                    partsJson = partsJson,
                ),
            ),
        )
        val exportedMessage = com.google.gson.JsonParser.parseString(exported).asJsonArray.single().asJsonObject

        assertEquals(attachmentJson, exportedMessage.get("attachmentJson").asString)
        assertEquals(partsJson, exportedMessage.get("partsJson").asString)
        assertEquals(false, exportedMessage.get("attachmentBytesIncluded").asBoolean)
    }
}
