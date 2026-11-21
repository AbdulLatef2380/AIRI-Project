package com.airi.assistant.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelDownloadWorkerContractTest {
    @Test
    fun uniqueWorkIdentityIsPerModelAndStable() {
        assertEquals("airi-download-alpha.gguf", ModelDownloadWorker.uniqueWorkName("alpha.gguf"))
        assertEquals(ModelDownloadWorker.uniqueWorkName("alpha.gguf"), ModelDownloadWorker.uniqueWorkName("alpha.gguf"))
        org.junit.Assert.assertNotEquals(
            ModelDownloadWorker.uniqueWorkName("alpha.gguf"),
            ModelDownloadWorker.uniqueWorkName("beta.gguf")
        )
    }
}
