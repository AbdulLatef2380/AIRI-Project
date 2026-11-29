package com.airi.assistant.marketplace

import com.airi.assistant.domain.customskill.SkillType

/**
 * Pure, Android-free checks for imported skills (audit 1.2, 1.3, 1.4, 1.5).
 * Kept separate from [GitHubSkillImporter] so it can be unit-tested on the JVM.
 */
object SkillImportPolicy {

    /** Tool/skill ids that imported skills must never take, in addition to the official library. */
    const val IMPORTED_ID_PREFIX = "custom_"

    private val ID_REGEX = Regex("^[a-z][a-z0-9_]{2,63}$")
    private val SHA_REGEX = Regex("^[0-9a-f]{40}$")

    /**
     * Allowlist (audit 1.3): an imported skill only calls an HTTPS endpoint, so only these are
     * accepted. Anything else is rejected, including permissions that did not exist when this
     * list was written.
     */
    val ALLOWED_PERMISSIONS: Set<String> = setOf(
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
    )

    // ── ids (1.4) ───────────────────────────────────────────────────────────

    /** Returns an error message, or null when [id] is acceptable. */
    fun checkId(id: String, reservedIds: Set<String>): String? {
        if (!ID_REGEX.matches(id)) {
            return "'id' must match ^[a-z][a-z0-9_]{2,63}\$ (lowercase letters, digits and underscores)"
        }
        val reservedLower = reservedIds.map { it.lowercase() }.toSet()
        if (id in reservedLower || storedId(id) in reservedLower) {
            return "'id' collides with a built-in skill or tool name"
        }
        return null
    }

    /** The id the skill is stored and exposed under: always carries [IMPORTED_ID_PREFIX]. */
    fun storedId(id: String): String =
        if (id.startsWith(IMPORTED_ID_PREFIX)) id else IMPORTED_ID_PREFIX + id

    // ── permissions (1.3) ───────────────────────────────────────────────────

    fun disallowedPermissions(permissions: List<String>): List<String> =
        permissions.map { it.trim() }.filter { it.isNotEmpty() && it !in ALLOWED_PERMISSIONS }.distinct()

    // ── type (1.5) ──────────────────────────────────────────────────────────

    /** Explicit `type` field: "api" or "webhook". Missing means API. Unknown values are rejected. */
    fun parseType(raw: String): SkillType? = when (raw.trim().lowercase()) {
        "", "api" -> SkillType.API
        "webhook" -> SkillType.WEBHOOK
        else -> null
    }

    // ── source URL (1.2) ────────────────────────────────────────────────────

    /** Where a manifest is fetched from, with the ref it refers to. */
    data class GitHubSource(
        val owner: String,
        val repo: String,
        val ref: String,
        val path: String,
    ) {
        val isPinned: Boolean get() = SHA_REGEX.matches(ref)
        fun rawUrl(): String = "https://raw.githubusercontent.com/$owner/$repo/$ref/$path"
    }

    private val SEGMENT = Regex("^[A-Za-z0-9._-]{1,100}$")

    /**
     * Accepts only `https://github.com/{owner}/{repo}[...]` (manifest `skill.json` on the default
     * branch, to be pinned by the caller) and
     * `https://raw.githubusercontent.com/{owner}/{repo}/{ref}/{path}.json`.
     * Every other host is rejected (null).
     */
    fun parseGitHubSource(input: String): GitHubSource? {
        val url = input.trim().substringBefore('#').substringBefore('?')
        if (url.startsWith("https://raw.githubusercontent.com/")) {
            val parts = url.removePrefix("https://raw.githubusercontent.com/").split("/")
            if (parts.size < 4) return null
            val (owner, repo, ref) = parts
            val path = parts.drop(3).joinToString("/")
            if (!path.endsWith(".json")) return null
            if (parts.any { it.isEmpty() || it == ".." || it == "." }) return null
            if (!SEGMENT.matches(owner) || !SEGMENT.matches(repo) || !SEGMENT.matches(ref)) return null
            return GitHubSource(owner, repo, ref, path)
        }
        if (url.startsWith("https://github.com/")) {
            val parts = url.removePrefix("https://github.com/").trimEnd('/').split("/")
            if (parts.size < 2) return null
            val owner = parts[0]
            val repo = parts[1].removeSuffix(".git")
            if (!SEGMENT.matches(owner) || !SEGMENT.matches(repo)) return null
            return GitHubSource(owner, repo, ref = "HEAD", path = "skill.json")
        }
        return null
    }

    fun isCommitSha(value: String): Boolean = SHA_REGEX.matches(value)
}
