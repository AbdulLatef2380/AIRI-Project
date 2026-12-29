package com.airi.assistant.attachments

import java.util.zip.ZipInputStream
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTemplatesTest {
    @Test
    fun everyTemplatePackagesABuildableLayoutWithGuide() {
        AppTemplate.entries.forEach { template ->
            val names = ZipInputStream(template.zip().inputStream()).use { zip ->
                generateSequence { zip.nextEntry }.map { it.name }.toList()
            }
            assertTrue(names.contains("${template.id}/settings.gradle.kts"))
            assertTrue(names.any { it.endsWith("MainActivity.java") })
            assertTrue(names.contains(AppBuildGuide.FILE_NAME))
        }
    }
}
