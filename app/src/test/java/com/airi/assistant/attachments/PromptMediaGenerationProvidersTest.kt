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
}
