package com.airi.assistant.ui.screens

import com.airi.assistant.ai.CapabilityIntentDetector
import com.airi.assistant.ai.CapabilityIntentDetector.Capability
import com.airi.assistant.attachments.AppTemplate
import java.io.File
import org.junit.Assert.assertEquals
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
        listOf("values", "values-ar").forEach { folder ->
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

    /** Templates are offered in Arabic only. */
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
}
