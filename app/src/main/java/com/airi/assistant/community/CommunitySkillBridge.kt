package com.airi.assistant.community

import com.airi.assistant.ai.skills.ArabicTextNormalizer
import com.airi.assistant.domain.customskill.CustomSkill
import com.airi.assistant.domain.customskill.CustomSkillSecurity
import com.airi.assistant.domain.customskill.LocalInstructionSkillPolicy
import com.airi.assistant.domain.customskill.SkillConfig
import com.airi.assistant.domain.customskill.SkillType
import org.json.JSONObject

/**
 * Turns an imported community manifest into a [CustomSkill], the form the agent loop can call.
 *
 * A manifest with a public HTTPS `endpoint` becomes a remote skill whose consent is the
 * "allow cloud" model setting. One with `instructions` runs on the active model.
 * Anything else has nothing to execute.
 */
object CommunitySkillBridge {
    const val ORIGIN = "community"

    /** Short, so the provider-facing tool name stays within its length limit. */
    fun storedId(communityId: String): String = "cm_" + communityId.filter(Char::isLetterOrDigit).take(12)

    fun toCustomSkill(skill: CommunitySkill): CustomSkill? {
        val json = runCatching { JSONObject(skill.rawJson) }.getOrNull() ?: return null
        val name = skill.name.trim().take(80)
        val description = skill.description.trim().take(500)
        if (name.length < 3 || description.isBlank()) return null
        val declared = json.optJSONArray("triggers")
        val triggers = (0 until (declared?.length() ?: 0))
            .map { declared?.optString(it).orEmpty().trim().take(120) }
            .filter { it.length >= 3 }
            .take(12)
            .ifEmpty { listOf(name) }
        val base = CustomSkill(
            id = storedId(skill.id),
            name = name,
            description = description,
            type = SkillType.API,
            config = SkillConfig(endpoint = "", bodyTemplate = """{"input": "{{input}}"}"""),
            isPremium = false,
            createdAt = skill.importedAtMs,
            triggerPhrases = triggers,
            category = "OTHER",
            origin = ORIGIN,
        )
        val endpoint = json.optString("endpoint").trim()
        if (endpoint.isNotEmpty()) {
            return if (CustomSkillSecurity.isValidEndpoint(endpoint)) {
                base.copy(config = base.config.copy(endpoint = endpoint))
            } else null
        }
        val instructions = json.optString("instructions").trim()
        if (!LocalInstructionSkillPolicy.isValid(name, description, instructions, "OTHER", triggers)) return null
        return base.copy(
            type = SkillType.LOCAL,
            config = SkillConfig(endpoint = "", method = "LOCAL", bodyTemplate = instructions),
        )
    }

    /** Ids of community skills the request names by a trigger phrase, so the planner exposes them. */
    fun matchingIds(skills: List<CustomSkill>, input: String, cloudAllowed: Boolean): Set<String> {
        val text = ArabicTextNormalizer.normalize(input)
        return skills.asSequence()
            .filter { it.origin == ORIGIN && (it.type == SkillType.LOCAL || cloudAllowed) }
            .filter { skill ->
                skill.triggerPhrases.orEmpty().any { phrase ->
                    val wanted = ArabicTextNormalizer.normalize(phrase)
                    wanted.isNotBlank() && ArabicTextNormalizer.containsAtWordBoundary(text, wanted)
                }
            }
            .map { it.id }
            .toSet()
    }
}
