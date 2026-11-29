package com.airi.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NativeInferenceGuardTest {
    private fun tmp(): File = java.nio.file.Files.createTempDirectory("airi-guard").toFile()

    @Test fun cleanRunLeavesNoCrash() {
        val d = tmp()
        assertNull(NativeInferenceGuard.onProcessStart(d))
        NativeInferenceGuard.begin("load", "/m/a.gguf")
        NativeInferenceGuard.end()
        assertNull(NativeInferenceGuard.onProcessStart(d))
        assertFalse(NativeInferenceGuard.shouldSkipAutoLoad("/m/a.gguf"))
    }

    @Test fun deathDuringLoadSuppressesAutoLoadOfThatFileOnly() {
        val d = tmp()
        NativeInferenceGuard.onProcessStart(d)
        NativeInferenceGuard.begin("load", "/m/a.gguf")      // process "dies" here: end() never runs
        val crash = NativeInferenceGuard.onProcessStart(d)    // next start
        assertEquals("load", crash!!.phase)
        assertEquals(1, crash.consecutive)
        assertTrue(NativeInferenceGuard.shouldSkipAutoLoad("/m/a.gguf"))
        assertFalse(NativeInferenceGuard.shouldSkipAutoLoad("/m/b.gguf"))
    }

    @Test fun explicitLoadOrSuccessLiftsSuppression() {
        val d = tmp()
        NativeInferenceGuard.onProcessStart(d)
        NativeInferenceGuard.begin("load", "/m/a.gguf")
        NativeInferenceGuard.onProcessStart(d)
        NativeInferenceGuard.clearSuppression("/m/a.gguf")
        assertFalse(NativeInferenceGuard.shouldSkipAutoLoad("/m/a.gguf"))
    }

    @Test fun deathDuringGenerationDoesNotBlockAutoLoad() {
        val d = tmp()
        NativeInferenceGuard.onProcessStart(d)
        NativeInferenceGuard.begin("generate", "/m/a.gguf")
        assertEquals("generate", NativeInferenceGuard.onProcessStart(d)!!.phase)
        assertFalse(NativeInferenceGuard.shouldSkipAutoLoad("/m/a.gguf"))
    }

    @Test fun repeatedCrashesOnSameModelAreCounted() {
        val d = tmp()
        NativeInferenceGuard.onProcessStart(d)
        NativeInferenceGuard.begin("load", "/m/a.gguf"); NativeInferenceGuard.onProcessStart(d)
        NativeInferenceGuard.begin("load", "/m/a.gguf")
        assertEquals(2, NativeInferenceGuard.onProcessStart(d)!!.consecutive)
    }
}
