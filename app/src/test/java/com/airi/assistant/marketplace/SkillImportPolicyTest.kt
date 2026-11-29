package com.airi.assistant.marketplace

import com.airi.assistant.domain.customskill.SkillType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillImportPolicyTest {

    private val sha = "0123456789abcdef0123456789abcdef01234567"

    @Test fun acceptsOnlyGitHubHosts() {
        assertNotNull(SkillImportPolicy.parseGitHubSource("https://github.com/acme/tool"))
        assertNotNull(SkillImportPolicy.parseGitHubSource("https://raw.githubusercontent.com/acme/tool/$sha/skill.json"))
        assertNull(SkillImportPolicy.parseGitHubSource("https://evil.example/skill.json"))
        assertNull(SkillImportPolicy.parseGitHubSource("https://evil.example/anything"))
        assertNull(SkillImportPolicy.parseGitHubSource("http://github.com/acme/tool"))
    }

    @Test fun rawUrlWithShaIsPinnedAndBranchIsNot() {
        assertTrue(SkillImportPolicy.parseGitHubSource("https://raw.githubusercontent.com/a/b/$sha/skill.json")!!.isPinned)
        assertFalse(SkillImportPolicy.parseGitHubSource("https://raw.githubusercontent.com/a/b/main/skill.json")!!.isPinned)
        assertFalse(SkillImportPolicy.parseGitHubSource("https://github.com/a/b")!!.isPinned)
    }

    @Test fun rejectsPathTraversalAndNonJson() {
        assertNull(SkillImportPolicy.parseGitHubSource("https://raw.githubusercontent.com/a/b/main/../x/skill.json"))
        assertNull(SkillImportPolicy.parseGitHubSource("https://raw.githubusercontent.com/a/b/main/readme.md"))
    }

    @Test fun idMustMatchStrictPattern() {
        val reserved = setOf("web_search")
        assertNull(SkillImportPolicy.checkId("sample_skill", reserved))
        listOf("A_skill", "a", "ab", "has space", "a/b", "../x", "1abc", "a".repeat(65)).forEach {
            assertNotNull("expected rejection of '$it'", SkillImportPolicy.checkId(it, reserved))
        }
    }

    @Test fun idCannotCollideWithBuiltIns() {
        assertNotNull(SkillImportPolicy.checkId("web_search", setOf("web_search")))
        assertNotNull(SkillImportPolicy.checkId("search", setOf("custom_search")))
    }

    @Test fun storedIdAlwaysHasPrefix() {
        assertEquals("custom_weather", SkillImportPolicy.storedId("weather"))
        assertEquals("custom_weather", SkillImportPolicy.storedId("custom_weather"))
    }

    @Test fun permissionsAreAnAllowlist() {
        assertTrue(SkillImportPolicy.disallowedPermissions(listOf("android.permission.INTERNET")).isEmpty())
        assertEquals(
            listOf("android.permission.READ_SMS", "android.permission.SYSTEM_ALERT_WINDOW"),
            SkillImportPolicy.disallowedPermissions(
                listOf("android.permission.INTERNET", "android.permission.READ_SMS", "android.permission.SYSTEM_ALERT_WINDOW")
            )
        )
    }

    @Test fun typeIsExplicit() {
        assertEquals(SkillType.API, SkillImportPolicy.parseType(""))
        assertEquals(SkillType.WEBHOOK, SkillImportPolicy.parseType("Webhook"))
        assertNull(SkillImportPolicy.parseType("shell"))
    }
}
