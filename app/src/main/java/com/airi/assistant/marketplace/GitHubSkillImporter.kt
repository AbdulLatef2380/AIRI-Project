package com.airi.assistant.marketplace

import android.util.Log
import com.airi.assistant.agent.browser.HostAddressPolicy
import com.airi.assistant.ai.skills.SkillManifest
import com.airi.assistant.ai.skills.LocalizedText
import com.airi.assistant.ai.skills.SkillPackageVerifier
import com.airi.assistant.domain.customskill.CustomSkill
import com.airi.assistant.domain.customskill.SkillConfig
import com.airi.assistant.domain.customskill.SkillType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import com.airi.assistant.ai.skills.OfficialSkillLibrary
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * GitHubSkillImporter — validates and imports AIRI skills from GitHub.
 *
 * Supported input formats:
 *  1. Raw URL to skill.json    (https://raw.githubusercontent.com/.../skill.json)
 *  2. GitHub repository URL    (https://github.com/user/repo) — auto-detects skill.json
 *  3. GitHub release URL       (https://github.com/user/repo/releases/...)
 *  4. Skill package archive    (ZIP containing skill.json — future)
 *
 * Validation pipeline:
 *  1. Fetch manifest
 *  2. Parse JSON → SkillManifest
 *  3. Validate required fields
 *  4. Check version semver format
 *  5. Validate dependency IDs
 *  6. Check permission safety (block dangerous permissions)
 *  7. Validate HTTPS endpoints
 *  8. Size limit check
 */
object GitHubSkillImporter {

    private const val TAG = "GitHubSkillImporter"

    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(HostAddressPolicy.PublicOnlyDns)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val SEMVER_REGEX = Regex("""^\d+\.\d+\.\d+(-[\w.]+)?(\+[\w.]+)?$""")

    // ── Public API ────────────────────────────────────────────────────────────

    data class ImportResult(
        val success:    Boolean,
        val skill:      CustomSkill?         = null,
        val manifest:   SkillManifest?       = null,
        val errors:     List<String>         = emptyList(),
        val warnings:   List<String>         = emptyList(),
        /** Localized counterparts of [errors] where a translation exists (audit 1.8); same order. */
        val errorTexts: List<LocalizedText>  = emptyList(),
        /** Commit the manifest was fetched at (audit 1.2). Shown on the approval screen. */
        val commitSha:  String?              = null,
        /** Host that will receive the skill's input once it runs. */
        val endpointHost: String?            = null
    )

    /** User-facing errors: localized when available, the English log text otherwise. */
    fun displayErrors(result: ImportResult, context: android.content.Context): List<String> =
        if (result.errorTexts.size == result.errors.size && result.errorTexts.isNotEmpty())
            result.errorTexts.map { it.resolve(context) } else result.errors

    private fun failure(res: Int, text: String, args: List<Any> = emptyList()) =
        ImportResult(false, errors = listOf(text), errorTexts = listOf(LocalizedText(res, args, text)))

    /**
     * Import a skill from a URL.
     *
     * Accepts raw JSON URLs, GitHub repo URLs, and release URLs.
     * Runs full validation before returning a [CustomSkill] ready to persist.
     */
    suspend fun importFromUrl(url: String): ImportResult = withContext(Dispatchers.IO) {
        Log.i(TAG, "Starting skill manifest import")

        val source = SkillImportPolicy.parseGitHubSource(url)
            ?: return@withContext failure(com.airi.assistant.R.string.import_err_unsupported_source,
                "Unsupported source. Only GitHub is accepted:\n" +
                "• https://raw.githubusercontent.com/user/repo/<commit-or-branch>/skill.json\n" +
                "• https://github.com/user/repo (skill.json at the repo root)")

        val pinned = try {
            pinToCommit(source)
        } catch (e: Exception) {
            return@withContext failure(com.airi.assistant.R.string.import_err_pin,
                args = listOf(e.message ?: ""), text =
                "Could not pin the skill to a commit: ${e.message}. " +
                "Use a raw.githubusercontent.com URL that contains a full 40-character commit SHA.")
        }
        val rawUrl = pinned.rawUrl()

        val jsonString = try {
            fetchContent(rawUrl)
        } catch (e: Exception) {
            return@withContext failure(com.airi.assistant.R.string.import_err_fetch, "Failed to fetch skill: ${e.message}", listOf(e.message ?: ""))
        }

        if (jsonString.length > 200_000) {
            return@withContext failure(com.airi.assistant.R.string.import_err_too_large, "Skill manifest too large (max 200KB)")
        }

        val json = try {
            JSONObject(jsonString)
        } catch (e: Exception) {
            return@withContext failure(com.airi.assistant.R.string.import_err_invalid_json, "Invalid JSON: ${e.message}", listOf(e.message ?: ""))
        }

        val validation = validateJson(json)
        if (!validation.isValid) {
            return@withContext ImportResult(false, errors = validation.errors, warnings = validation.warnings)
        }

        val manifest = try {
            SkillManifest.fromJson(json)
        } catch (e: Exception) {
            return@withContext failure(com.airi.assistant.R.string.import_err_parse, "Failed to parse manifest: ${e.message}", listOf(e.message ?: ""))
        }

        // Phase D: package integrity + version compatibility verification
        val verifyResult = SkillPackageVerifier.verify(jsonString, manifest)
        if (!verifyResult.passed) {
            Log.w(TAG, "SkillPackageVerifier rejected '${manifest.id}': ${verifyResult.errors}")
            return@withContext ImportResult(
                success  = false,
                errors   = verifyResult.errors,
                warnings = validation.warnings + verifyResult.warnings,
                errorTexts = verifyResult.errorTexts,
            )
        }
        val mergedWarnings = validation.warnings + verifyResult.warnings

        val skillType = SkillImportPolicy.parseType(json.optString("type"))
            ?: return@withContext failure(com.airi.assistant.R.string.import_err_type, "'type' must be \"api\" or \"webhook\"")
        val endpointHost = manifest.endpoint?.let { MarketplaceInstallPolicy.endpointHost(it) }
        val provenance = listOf(
            "Fetched at commit ${pinned.ref} (${pinned.owner}/${pinned.repo}).",
            "Skill input will be sent to ${endpointHost ?: "an unknown host"}."
        )
        val mergedWithProvenance = validation.warnings + verifyResult.warnings + provenance

        val skill = manifestToCustomSkill(manifest, skillType)
        Log.i(TAG, "Skill imported successfully: ${manifest.id} v${manifest.version} (verifier passed, ${mergedWarnings.size} warnings)")

        ImportResult(
            success  = true,
            skill    = skill,
            manifest = manifest,
            warnings = mergedWithProvenance,
            commitSha = pinned.ref,
            endpointHost = endpointHost
        )
    }

    /**
     * Validate a raw JSON string as an AIRI skill manifest.
     */
    fun validateJsonString(jsonString: String): ValidationResult {
        val json = runCatching { JSONObject(jsonString) }.getOrElse {
            return ValidationResult(false, listOf("Invalid JSON: ${it.message}"))
        }
        return validateJson(json)
    }

    // ── URL resolution ─────────────────────────────────────────────────────────

    /**
     * Returns [source] with its ref replaced by a full commit SHA. A branch name (or HEAD) is
     * resolved once through the GitHub API and the SHA is used for the fetch, so the publisher
     * cannot swap the content after the user has reviewed it.
     */
    private fun pinToCommit(source: SkillImportPolicy.GitHubSource): SkillImportPolicy.GitHubSource {
        if (source.isPinned) return source
        val api = "https://api.github.com/repos/${source.owner}/${source.repo}/commits/${source.ref}"
        val request = Request.Builder().url(api)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "AIRI-Skill-Importer/1.0")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw Exception("GitHub API HTTP ${response.code}")
            val body = response.body ?: throw Exception("Empty GitHub API response")
            val src = body.source()
            src.request(1_000_000L)
            val sha = JSONObject(src.buffer.readUtf8()).optString("sha")
            if (!SkillImportPolicy.isCommitSha(sha)) throw Exception("GitHub returned no commit SHA")
            return source.copy(ref = sha)
        }
    }

    // ── Fetch ──────────────────────────────────────────────────────────────────

    private fun fetchContent(url: String): String {
        val allowedUrl = when (val decision = MarketplaceInstallPolicy.checkHttpsPublicUrl(url)) {
            is MarketplaceInstallPolicy.UrlDecision.Allowed -> decision.normalizedUrl
            is MarketplaceInstallPolicy.UrlDecision.Rejected -> throw IllegalArgumentException("Manifest URL rejected: ${decision.reason}")
        }
        val request  = Request.Builder().url(allowedUrl)
            .header("Accept", "application/json, text/plain, */*")
            .header("User-Agent", "AIRI-Skill-Importer/1.0")
            .build()
        val response = client.newCall(request).execute()
        response.use {
            if (!it.isSuccessful) throw Exception("HTTP ${it.code}: ${it.message}")
            if (it.body == null) throw Exception("Empty response body")
            val body = it.body!!
            val limit = 200_000L
            if (body.contentLength() > limit) throw Exception("Skill manifest too large (max 200KB)")
            val source = body.source()
            source.request(limit + 1)
            if (source.buffer.size > limit) throw Exception("Skill manifest too large (max 200KB)")
            return source.buffer.readUtf8()
        }
    }

    // ── Validation ────────────────────────────────────────────────────────────

    data class ValidationResult(
        val isValid:  Boolean,
        val errors:   List<String>   = emptyList(),
        val warnings: List<String>   = emptyList()
    )

    private fun validateJson(json: JSONObject): ValidationResult {
        val errors   = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val id = json.optString("id")
        if (id.isBlank()) {
            errors.add("'id' is required (unique slug, e.g. 'my_skill')")
        } else {
            SkillImportPolicy.checkId(id, reservedIds())?.let { errors.add(it) }
        }

        val name = json.optString("name")
        when {
            name.isBlank()   -> errors.add("'name' is required")
            name.length < 3  -> errors.add("'name' must be at least 3 characters")
            name.length > 80 -> errors.add("'name' must be 80 characters or fewer")
        }

        val desc = json.optString("description")
        when {
            desc.isBlank()    -> errors.add("'description' is required")
            desc.length < 10  -> errors.add("'description' must be at least 10 characters")
            desc.length > 500 -> errors.add("'description' must be 500 characters or fewer")
        }

        val version = json.optString("version")
        when {
            version.isBlank()              -> errors.add("'version' is required (semver, e.g. 1.0.0)")
            !SEMVER_REGEX.matches(version) -> errors.add("'version' must be valid semver (e.g. 1.0.0, 2.1.0-beta)")
        }

        val author = json.optString("author")
        if (author.isBlank()) errors.add("'author' is required")

        val tools = json.optJSONArray("tools")
        if (tools == null || tools.length() == 0) {
            warnings.add("No 'tools' defined. Add tool definitions so the agent can invoke this skill automatically.")
        } else if (tools.length() > 20) {
            errors.add("A skill can have at most 20 tools")
        }

        val perms = json.optJSONArray("permissions")
        if (perms != null) {
            val declared = (0 until perms.length()).map { perms.optString(it) }
            SkillImportPolicy.disallowedPermissions(declared).forEach { perm ->
                errors.add("Permission '$perm' is not on the allowed list for imported skills. Remove it to proceed.")
            }
        }

        val endpoint = json.optString("endpoint")
        if (endpoint.isBlank()) {
            errors.add("'endpoint' is required for an executable skill")
        } else if (MarketplaceInstallPolicy.checkHttpsPublicUrl(endpoint) !is MarketplaceInstallPolicy.UrlDecision.Allowed) {
            errors.add("'endpoint' must use HTTPS and a public host without URL credentials")
        }

        if (!json.has("id")) warnings.add("Skill does not declare an 'id'. One will be auto-generated.")
        if (json.optString("license").isBlank()) warnings.add("No 'license' specified — consider adding a SPDX identifier (e.g. MIT).")
        if (json.optString("repository_url").isBlank()) warnings.add("No 'repository_url' — helps with trust and discoverability.")

        return ValidationResult(errors.isEmpty(), errors, warnings)
    }

    // ── Conversion ────────────────────────────────────────────────────────────

    private fun reservedIds(): Set<String> = runCatching {
        OfficialSkillLibrary.ALL.flatMap { entry ->
            listOf(entry.manifest.id) + entry.manifest.tools.map { it.name }
        }.toSet()
    }.getOrDefault(emptySet()) + RESERVED_TOOL_IDS

    private fun manifestToCustomSkill(manifest: SkillManifest, type: SkillType): CustomSkill {
        val endpoint = requireNotNull(manifest.endpoint) { "Validated manifest is missing an endpoint" }

        return CustomSkill(
            id          = SkillImportPolicy.storedId(manifest.id.ifBlank { UUID.randomUUID().toString() }),
            name        = manifest.name,
            description = manifest.description,
            type        = type,
            config      = SkillConfig(
                endpoint     = endpoint,
                method       = "POST",
                bodyTemplate = buildDefaultBodyTemplate(manifest)
            ),
            createdAt   = System.currentTimeMillis(),
            requiredPermissions = manifest.permissions.distinct()
        )
    }

    /** Core tool names an imported id must never shadow, in addition to the official library. */
    private val RESERVED_TOOL_IDS = setOf(
        "web_search", "web_fetch", "read_file", "write_file", "run_command", "calculator",
        "set_alarm", "create_event", "send_message", "open_app", "browser", "memory"
    )

    private fun buildDefaultBodyTemplate(manifest: SkillManifest): String {
        val params = manifest.tools.firstOrNull()?.parameters?.keys?.joinToString(", ") { key ->
            "\"$key\": \"{{$key}}\""
        } ?: "\"input\": \"{{input}}\""
        return "{$params}"
    }
}
