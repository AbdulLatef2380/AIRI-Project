package com.airi.assistant.ui.generative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GenUiStreamParserTest {
    private val full = "Intro.\n\n```airi-ui\n{\"version\":1,\"title\":\"T\",\"blocks\":[" +
        "{\"type\":\"stat\",\"id\":\"a\",\"value\":\"} ] \\\" {\"}," +
        "{\"type\":\"table\",\"id\":\"b\",\"headers\":[\"x\",\"y\"],\"rows\":[[\"1\",\"2\"]]}" +
        "]}\n```\n\nDone."

    private fun ids(text: String) = GenerativeUiStreamParser.preview(text)?.document?.blocks?.map { it.id }.orEmpty()

    @Test fun blocksAppearOneByOneAndNeverDisappear() {
        var seen = emptyList<String>()
        for (end in 0..full.length) {
            val now = ids(full.substring(0, end))
            assertEquals("prefix $end", seen, now.take(seen.size))
            seen = now
        }
        assertEquals(listOf("a", "b"), seen)
    }

    @Test fun firstBlockShowsBeforeTheSecondIsWritten() {
        val partial = full.substring(0, full.indexOf("{\"type\":\"table\"") + 10)
        val preview = GenerativeUiStreamParser.preview(partial)!!
        assertEquals(listOf("a"), preview.document.blocks.map { it.id })
        assertEquals("Intro.", preview.leadingText)
        assertEquals("T", preview.surfaces.single().document.title)
    }

    @Test fun halfWrittenOpenerIsNotShownAsCode() {
        assertEquals("Intro.\n", GenerativeUiStreamParser.project("Intro.\n```airi-u"))
        assertEquals("a\n```\ncode\n```", GenerativeUiStreamParser.project("a\n```\ncode\n```"))
    }

    @Test fun invalidBlocksAndOtherVersionsAreSkipped() {
        assertNull(GenerativeUiStreamParser.preview("```airi-ui\n{\"version\":2,\"blocks\":[{\"type\":\"stat\",\"id\":\"a\",\"value\":\"1\"}"))
        assertEquals(
            listOf("b"),
            ids("```airi-ui\n{\"version\":1,\"blocks\":[{\"type\":\"nope\",\"id\":\"a\"},{\"type\":\"stat\",\"id\":\"b\",\"value\":\"1\"},{\"ty"),
        )
    }

    @Test fun draftStateMovesToTheFinishedMessage() {
        val store = GenerativeUiStateStore()
        val draft = GenerativeUiStateStore.key(GenerativeUiStateStore.DRAFT_MESSAGE_ID, "c")
        store.update(draft) { it.copy(checkedItems = mapOf("i" to true)) }
        store.adoptDraft("42")
        assertEquals(true, store.state(GenerativeUiStateStore.key("42", "c")).checkedItems["i"])
        assertEquals(emptyMap<String, Boolean>(), store.state(draft).checkedItems)
    }
}
