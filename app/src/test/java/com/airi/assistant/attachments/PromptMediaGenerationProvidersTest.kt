package com.airi.assistant.attachments

import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.GenerationRequirement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PromptMediaGenerationProvidersTest {
    @Test fun geminiProvidesDedicatedMusicAndVideoRoutes() {
        val music = PromptMediaGenerationProviders.create(
            CloudProvider.GEMINI,
            "test-key",
            GenerationRequirement.MUSIC,
        )
        val video = PromptMediaGenerationProviders.create(
            CloudProvider.GEMINI,
            "test-key",
            GenerationRequirement.VIDEO,
        )

        assertNotNull(music)
        assertEquals("gemini.lyria.music.v1", music?.routeId)
        assertNotNull(video)
        assertEquals("gemini.omni.video.v1", video?.routeId)
    }

    @Test fun openrouterProvidesVideoButNeverClaimsMusic() {
        val video = PromptMediaGenerationProviders.create(
            CloudProvider.OPENROUTER,
            "test-key",
            GenerationRequirement.VIDEO,
        )

        assertNotNull(video)
        assertEquals("openrouter.video.dynamic.v1", video?.routeId)
        assertNull(PromptMediaGenerationProviders.create(
            CloudProvider.OPENROUTER,
            "test-key",
            GenerationRequirement.MUSIC,
        ))
    }

    @Test fun unsupportedProvidersDoNotPretendToGenerateMedia() {
        assertNull(PromptMediaGenerationProviders.create(
            CloudProvider.OPENAI,
            "test-key",
            GenerationRequirement.VIDEO,
        ))
        assertNull(PromptMediaGenerationProviders.create(
            CloudProvider.ANTHROPIC,
            "test-key",
            GenerationRequirement.MUSIC,
        ))
    }

    @Test fun imagesUseTheChatProviderAndOnlyWhereItCan() {
        listOf(CloudProvider.GEMINI, CloudProvider.OPENAI, CloudProvider.OPENROUTER).forEach {
            val image = PromptMediaGenerationProviders.createImage(it, "test-key")
            assertNotNull(image)
            assertEquals("image.${it.name.lowercase()}.v1", image?.routeId)
        }
        assertNull(PromptMediaGenerationProviders.createImage(CloudProvider.ANTHROPIC, "test-key"))
        assertNull(PromptMediaGenerationProviders.createImage(CloudProvider.CUSTOM, "test-key"))
    }

    @Test fun imageSizeAndTypeFollowTheRequestAndBytes() {
        assertEquals("1536x1024", PromptMediaGenerationProviders.openAiImageSize(1920, 1080))
        assertEquals("9:16", PromptMediaGenerationProviders.imageAspectRatio(1080, 1920))
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(8)
        assertEquals("image/png", PromptMediaGenerationProviders.imageMimeType(png))
        assertNull(PromptMediaGenerationProviders.imageMimeType(ByteArray(12)))
    }

    @Test fun videoPricesAreReadFromTheCataloguesRealKeys() {
        val price = PromptMediaGenerationProviders::videoPricePerSecond
        assertEquals(0.05, price(mapOf("duration_seconds_with_audio_720p" to "0.05", "duration_seconds_with_audio" to "0.08"), true)!!, 1e-9)
        assertEquals(0.03, price(mapOf("cents_per_video_output_second_720p" to "3"), true)!!, 1e-9)
        assertEquals(0.1512, price(mapOf("video_tokens" to "0.000007"), true)!!, 1e-9)
        assertNull(price(mapOf("generate" to "1"), true))
    }
}
