package com.airi.assistant.ui.screens

import com.airi.assistant.ai.CapabilityIntentDetector
import com.airi.assistant.ai.CapabilityIntentDetector.Capability
import com.airi.assistant.attachments.AppTemplate
import com.airi.assistant.attachments.PptxGenerator
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreationRequestTest {
    private val expected = mapOf(
        "website" to Capability.WEBSITE_GENERATE, "slides" to Capability.PRESENTATION_GENERATE, "app" to Capability.APP_GENERATE,
        "game" to Capability.WEBSITE_GENERATE, "image" to Capability.IMAGE_GENERATE,
        "video" to Capability.VIDEO_GENERATE, "music" to Capability.MUSIC_GENERATE,
    )
    private val addons = listOf(
        "addon_whatsapp", "addon_contact_request", "addon_map", "addon_dark", "addon_seo", "addon_reference_request",
    )

    /** Reads the shipped strings, so a reworded line that changes the tool fails here. */
    private fun strings(folder: String): (String) -> String {
        val xml = File("src/main/res/$folder/strings.xml").readText()
        return { name ->
            xml.substringAfter("name=\"creation_$name\">").substringBefore("</string>")
                .removeSurrounding("\"").replace("\\'", "'")
        }
    }

    private fun tools(request: String) =
        CapabilityIntentDetector.detectGenerationCapabilities(CapabilityIntentDetector.normalize(request))

    private fun extras(text: (String) -> String, mode: String, style: Int, template: String?): List<String> = listOfNotNull(
        template?.let { text("template_line").replace("%1\$s", it) },
        "${text("style")}: ${text("${mode}_style$style")}",
        if (mode != "website") null
        else text("addons_line").replace("%1\$s", addons.joinToString(text("list_separator")) { text(it) }),
    )

    @Test
    fun everyStarterWithEveryChipReachesItsTool() {
        listOf("values", "values-ar", "values-es", "values-zh").forEach { folder ->
            val text = strings(folder)
            expected.forEach { (mode, capability) ->
                (1..3).forEach { starter ->
                    (1..3).forEach { style ->
                        val request = CreationRequest.compose(
                            text("${mode}_lead"), text("${mode}_start$starter"), extras(text, mode, style, null),
                        )
                        assertEquals("$folder: $request", setOf(capability), tools(request))
                    }
                }
            }
        }
    }

    @Test
    fun everyTemplateKeepsItsTool() {
        val text = strings("values-ar")
        WebTemplates.all.forEach {
            val request = CreationRequest.compose(text("website_lead"), it.name, extras(text, "website", 1, it.brief))
            assertEquals(request, setOf(Capability.WEBSITE_GENERATE), tools(request))
        }
        AppTemplate.entries.forEach {
            val brief = text("app_template_brief").replace("%1\$s", it.title)
            val request = CreationRequest.compose(text("app_lead"), it.title, extras(text, "app", 1, brief))
            assertEquals(request, setOf(Capability.APP_GENERATE), tools(request))
        }
    }

    private val folders = mapOf("en" to "values", "es" to "values-es", "zh" to "values-zh")

    @Test
    fun everyTranslatedTemplateKeepsItsTool() {
        folders.forEach { (language, folder) ->
            val text = strings(folder)
            WebTemplates.of(language).forEach {
                val request = CreationRequest.compose(text("website_lead"), it.name, extras(text, "website", 1, it.brief))
                assertEquals("$language: $request", setOf(Capability.WEBSITE_GENERATE), tools(request))
            }
            AppTemplate.entries.forEach {
                val title = it.title(language)
                val brief = text("app_template_brief").replace("%1\$s", title)
                val request = CreationRequest.compose(text("app_lead"), title, extras(text, "app", 1, brief))
                assertEquals("$language: $request", setOf(Capability.APP_GENERATE), tools(request))
            }
            CreationCatalog.all.forEach { source ->
                val template = requireNotNull(CreationCatalog.byId(source.id, language))
                assertTrue("$language: ${source.id}", template.title != source.title && template.category != source.category)
                val mode = template.mode.lowercase()
                val wanted = expected.getValue(mode)
                listOf(template.prompt, template.title).forEach { words ->
                    val parts = template.parts.joinToString(text("list_separator"))
                    val lines = if (mode != "slides") listOf(
                        text("template_line").replace("%1\$s", template.title),
                        text("includes_line").replace("%1\$s", parts),
                    ) else listOf(
                        text("slides_format"),
                        text("slides_outline").replace("%1\$s", parts),
                        text("slides_count_line").replace("%1\$d", "8").replace("%2\$d", "12"),
                        text("slides_pack_line").replace("%1\$s", template.pack),
                        text("template_line").replace("%1\$s", template.title),
                    )
                    val request = CreationRequest.compose(text("${mode}_lead"), words, lines, wanted)
                    assertEquals("$language ${template.id}: $request", setOf(wanted), tools(request))
                }
            }
        }
    }

    @Test
    fun anAppNameKeepsTheAppTool() {
        val text = strings("values-ar")
        listOf("استوديو صور", "محل أغاني وموسيقى", "فيديو برو").forEach { name ->
            val request = CreationRequest.compose(
                text("app_lead"), AppTemplate.STORE.title, listOf(text("app_name_line").replace("%1\$s", name)),
            )
            assertEquals(request, setOf(Capability.APP_GENERATE), tools(request))
        }
    }

    /** A shop may be called after a photo studio or a song; the request is still for a website. */
    @Test
    fun ownerChoicesKeepTheWebsiteTool() {
        val text = strings("values-ar")
        val names = listOf("استوديو صور", "محل أغاني وموسيقى", "تطبيق الخير", "فيديو برو", "ملف الإنجاز")
        WebTemplates.all.forEach {
            names.forEach { name ->
                val request = CreationRequest.compose(
                    text("website_lead"), it.name,
                    listOf(
                        text("template_line").replace("%1\$s", it.briefWith("966500000000")),
                        text("site_name_line").replace("%1\$s", name),
                        text("headline_line").replace("%1\$s", name),
                    ),
                )
                assertEquals(request, setOf(Capability.WEBSITE_GENERATE), tools(request))
            }
        }
    }

    @Test
    fun wordsThatAlreadyAskGetNoSecondLead() {
        val words = "أنشئ لي موقعاً لمتجر عطور"
        assertEquals(
            "$words\nالأسلوب: هادئ",
            CreationRequest.compose("أنشئ موقعاً إلكترونياً", words, listOf("الأسلوب: هادئ")),
        )
    }

    @Test
    fun plainWordsGetTheLead() {
        assertEquals("Create a website: a bakery", CreationRequest.compose("Create a website", "  a bakery ", emptyList()))
    }

    @Test
    fun commandsQuestionsAndEmptyTextAreSentAsTyped() {
        listOf("/skill:web_search cafés", "@notes", "how long will it take?", "كم يستغرق؟", "  ").forEach {
            assertEquals(it, CreationRequest.compose("Create a website", it, listOf("Style: Calm")))
        }
    }

    /** Every catalog card, with every option switched on, must still reach its own tool. */
    @Test
    fun everyCatalogTemplateReachesItsTool() {
        val text = strings("values-ar")
        val separator = text("list_separator")
        CreationCatalog.all.forEach { template ->
            val mode = template.mode.lowercase()
            val slides = mode == "slides"
            (1..3).forEach { style ->
                val lines = listOfNotNull(
                    if (slides) text("slides_format") else null,
                    if (slides) text("slides_outline").replace("%1\$s", template.parts.joinToString(separator)) else null,
                    if (slides) text("slides_count_line").replace("%1\$d", "8").replace("%2\$d", "12") else null,
                    if (slides) text("slides_pack_line").replace("%1\$s", template.pack) else null,
                    text("template_line").replace("%1\$s", template.title),
                    if (slides) null else text("includes_line").replace("%1\$s", template.parts.joinToString(separator)),
                    "${text("style")}: ${text("${mode}_style$style")}",
                )
                val wanted = Capability.PRESENTATION_GENERATE.takeIf { slides }
                // The prompt as offered, and the owner's own short words with the template attached.
                listOf(template.prompt, template.title).forEach { words ->
                    val request = CreationRequest.compose(text("${mode}_lead"), words, lines, wanted)
                    assertEquals("${template.id}: $request", setOf(expected.getValue(mode)), tools(request))
                }
            }
        }
    }

    @Test
    fun catalogIsConsistent() {
        val all = CreationCatalog.all
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(emptyList<String>(), all.map { it.id }.filter { id -> AppTemplate.entries.any { it.id == id } })
        all.filter { it.mode == "SLIDES" }.forEach {
            assertTrue(it.id, PptxGenerator.Pack.entries.any { pack -> pack.id == it.pack })
        }
        all.forEach { assertTrue(it.id, it.parts.size >= 3 && it.prompt.length < 200) }
        assertEquals(WebTemplates.all.size, WebTemplates.all.map { it.name }.toSet().size)
    }

    /** No violet or indigo in cards or decks. */
    @Test
    fun noPurpleAccents() {
        val colours = CoverPalette.entries.flatMap { listOf(it.paper, it.accent) } +
            PptxGenerator.Pack.entries.flatMap { listOf(it.background, it.accent) }.map { it.toLong(16) }
        colours.forEach {
            val r = (it shr 16 and 0xFF) / 255.0
            val g = (it shr 8 and 0xFF) / 255.0
            val b = (it and 0xFF) / 255.0
            val max = maxOf(r, g, b)
            val delta = max - minOf(r, g, b)
            if (delta > 0.15) {
                val hue = 60 * when (max) {
                    r -> ((g - b) / delta + 6) % 6
                    g -> (b - r) / delta + 2
                    else -> (r - g) / delta + 4
                }
                assertTrue("%06X".format(it and 0xFFFFFF), hue < 230 || hue > 320)
            }
        }
    }

    @Test
    fun searchFoldsArabicLetters() {
        assertTrue(CreationCatalog.matches("الاسبوع", "حصيلة الأسبوع"))
        assertTrue(CreationCatalog.matches("", "أي شيء"))
        assertFalse(CreationCatalog.matches("رياضيات", "حصيلة الأسبوع"))
    }
}
