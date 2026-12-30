package com.airi.assistant.attachments

import java.util.zip.ZipInputStream
import org.junit.Assert.assertFalse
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

    @Test
    fun generatedProjectsSpeakTheChosenLanguage() {
        val arabic = Regex("[\\u0600-\\u06FF]")
        listOf("en", "es", "zh").forEach { language ->
            AppTemplate.entries.forEach { template ->
                template.files(language).forEach { (name, text) ->
                    assertFalse("$language: $name", arabic.containsMatchIn(text))
                }
            }
        }
    }

    @Test
    fun ownerChoicesReachTheProjectAndCannotBreakIt() {
        val options = AppOptions("Nile \"shop\" <&>", "249900000000", listOf("Dates" to "15", "" to "x"))
        val files = AppTemplate.STORE.files("en", options)
        val java = files.getValue("store/app/src/main/java/com/example/store/MainActivity.java")
        assertTrue(java.contains("title.setText(\"Nile shop\")"))
        assertTrue(java.contains("{\"Dates\", \"Second product\", \"Third product\"}"))
        assertTrue(java.contains("{15, 25, 40}"))
        assertTrue(java.contains("https://wa.me/249900000000?text="))
        assertTrue(files.getValue("store/app/src/main/AndroidManifest.xml").contains("android:label=\"Nile shop\""))
    }
}
