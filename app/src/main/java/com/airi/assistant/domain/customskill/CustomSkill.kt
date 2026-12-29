package com.airi.assistant.domain.customskill

data class CustomSkill(
    val id: String,
    val name: String,
    val description: String,
    val type: SkillType,
    val config: SkillConfig,
    val isPremium: Boolean = true,
    val createdAt: Long,
    val permission: SkillPermission? = null,
    // Nullable for Gson compatibility with records written before this field existed.
    val requiredPermissions: List<String>? = null,
    /** Intent phrases used for catalog discovery; nullable for older Gson records. */
    val triggerPhrases: List<String>? = null,
    /** User-facing skill category; nullable for older Gson records. */
    val category: String? = null,
    /** Dependency metadata retained from the imported manifest. */
    val dependencies: List<String> = emptyList(),
    val connectorActionDependencies: List<String> = emptyList(),
    val runtimeCapabilities: List<String> = emptyList(),
    /** Set only by AIRI's own import paths, never read from a manifest. Null for older records. */
    val origin: String? = null,
) {
    fun effectivePermission(): SkillPermission =
        permission ?: SkillPermissionEnforcer.deriveFromMethod(config.method)
}

enum class SkillType { API, WEBHOOK, LOCAL }

data class SkillConfig(
    val endpoint: String,
    val method: String = "POST",
    val headers: Map<String, String> = emptyMap(),
    val bodyTemplate: String
)
