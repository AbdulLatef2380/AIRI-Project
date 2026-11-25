package com.airi.assistant.ai.skills.impl

import android.content.Context
import com.airi.assistant.ai.skills.AiriSkill
import com.airi.assistant.ai.skills.SkillContext
import com.airi.assistant.ai.skills.SkillParamDef
import com.airi.assistant.ai.skills.SkillRegistry
import com.airi.assistant.ai.skills.SkillResult
import com.airi.assistant.ai.skills.SkillRiskLevel
import com.airi.assistant.ai.skills.SkillToolDefinition
import org.json.JSONArray
import org.json.JSONObject

/** Trusted persistence boundary for model-authored, instruction-only skills. */
class SkillCreatorSkill(context: Context) : AiriSkill {
    private val registry = SkillRegistry.shared(context.applicationContext)

    override val skillId = "skill_creator"
    override val name = "Skill Creator"
    override val displayName = "Create a reusable skill"
    override val description = "When the user explicitly asks to create a reusable skill—or when no available skill or approved tool can accomplish a recurring task—explain why a new skill would help and ask permission before starting. Collect its name, purpose, instructions, category and trigger phrases; save only after the user reviews the proposal and the trusted save confirmation. Instruction-only: it cannot install code, grant permissions, configure endpoints, or control the phone."
    override val author = "AIRI Official"
    override val category = "PRODUCTIVITY"
    override val isOfficial = true
    override val riskLevel = SkillRiskLevel.HIGH
    override val requiresConfirmation = true
    override val examples = listOf("Create a reusable skill", "Help me build a skill", "أنشئ مهارة جديدة")
    override val parameters = mapOf(
        "name" to "string — concise user-facing skill name",
        "description" to "string — what the skill does",
        "instructions" to "string — reusable behavior instructions, not executable code",
        "category" to "string — UTILITY, SEARCH, PRODUCTIVITY, COMMUNICATION, AI, DEVELOPER, MEDIA, DOCUMENTS, CREATIVE, GAMES, SYSTEM, OTHER",
        "trigger_phrases" to "string — comma-separated examples of when to use the skill",
    )
    override val toolDefinitions = listOf(
        SkillToolDefinition(
            name = "create_skill",
            description = "Save a reusable instruction-only skill to the user's AIRI skill catalog. For unsupported recurring tasks, first explain the gap and ask whether the user wants skill creation. Call this save tool only after the user has reviewed the name, purpose, instructions and limitations, explicitly asked to save, and approved the trusted confirmation. This action always waits for confirmation.",
            dangerous = true,
            parameters = mapOf(
                "name" to SkillParamDef("string", "Skill display name", minLength = 3, maxLength = 80),
                "description" to SkillParamDef("string", "Skill purpose and user-facing description", minLength = 10, maxLength = 500),
                "instructions" to SkillParamDef("string", "Reusable natural-language behavior; must not be source code", minLength = 20, maxLength = 5000),
                "category" to SkillParamDef("string", "Supported skill category", allowedValues = CATEGORIES),
                "trigger_phrases" to SkillParamDef("string", "Comma-separated example intents", required = false, maxLength = 1000),
            ),
        )
    )

    override fun score(input: String, context: SkillContext): Int {
        val text = input.lowercase()
        val signals = listOf("create a skill", "make a skill", "save this skill", "build a skill", "إنشاء مهارة", "انشئ مهارة", "أنشئ مهارة", "احفظ المهارة", "اصنع مهارة")
        return if (signals.any(text::contains)) 100 else 0
    }

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val name = params["name"]?.toString().orEmpty()
        val description = params["description"]?.toString().orEmpty()
        val instructions = params["instructions"]?.toString().orEmpty()
        val category = params["category"]?.toString().orEmpty().uppercase(java.util.Locale.ROOT)
        val triggers = params["trigger_phrases"]?.toString().orEmpty()
            .split(',', '\n', ';').map(String::trim).filter(String::isNotBlank)
        val saved = registry.registerLocalInstructionSkill(name, description, instructions, category, triggers)
            ?: return SkillResult(false, "", "The skill was not saved. Check that the name, description, instructions and supported category meet the limits.", skillId)
        val triggerText = saved.triggerPhrases.orEmpty().joinToString(", ").ifBlank { "No trigger phrases specified" }
        val ui = JSONObject()
            .put("version", 1)
            .put("title", "Skill saved")
            .put("description", "It is now available in My Skills and can be reused with the active model.")
            .put("blocks", JSONArray().apply {
                put(stat("saved_skill_name", "Skill", saved.name))
                put(stat("saved_skill_category", "Category", saved.category ?: "OTHER"))
                put(stat("saved_skill_triggers", "Use when", triggerText))
            })
        return SkillResult(
            success = true,
            data = "Saved and enabled '${saved.name}'. It is stored locally and will remain available after restarting AIRI. It uses the currently active model and has a text-generation boundary only; it cannot run code or perform device, file, network, or media actions. Use it when: $triggerText\n\n```airi-ui\n$ui\n```",
            skillName = skillId,
            metadata = mapOf("createdSkillId" to saved.id, "category" to (saved.category ?: "OTHER"), "saved" to "true"),
        )
    }

    private fun stat(id: String, title: String, value: String): JSONObject = JSONObject()
        .put("type", "stat")
        .put("id", id)
        .put("title", title)
        .put("value", value)

    companion object {
        val CATEGORIES = setOf("UTILITY", "SEARCH", "PRODUCTIVITY", "COMMUNICATION", "AI", "DEVELOPER", "MEDIA", "DOCUMENTS", "CREATIVE", "GAMES", "SYSTEM", "OTHER")
    }
}
