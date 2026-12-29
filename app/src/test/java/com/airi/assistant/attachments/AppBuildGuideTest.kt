package com.airi.assistant.attachments

import org.junit.Assert.assertTrue
import org.junit.Test

class AppBuildGuideTest {
    @Test
    fun gradleProjectGetsBuildStepsForItsOwnFolder() {
        val guide = AppBuildGuide.forFiles(listOf("todo/settings.gradle.kts", "todo/app/build.gradle.kts"))
        assertTrue(guide.contains("gradle -p \"todo\" assembleDebug"))
    }

    @Test
    fun otherProjectsGetNoAndroidSteps() {
        assertTrue(!AppBuildGuide.forFiles(listOf("main.py")).contains("assembleDebug"))
    }
}
