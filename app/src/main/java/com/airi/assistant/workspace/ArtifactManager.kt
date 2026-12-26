package com.airi.assistant.workspace

import android.content.Context
import com.airi.assistant.attachments.ArtifactFormatVerifier
import com.airi.assistant.core.ExecutionTraceGateway
import android.util.Log
import com.airi.assistant.memory.dao.ArtifactDao
import com.airi.assistant.memory.entity.ArtifactEntity
import com.airi.assistant.agent.durable.DurableTaskManager
import com.airi.assistant.execution.privacy.PrivacyGuard
import com.airi.assistant.ui.activity.ActivityCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import android.net.Uri
import androidx.core.content.FileProvider
import java.text.SimpleDateFormat
import java.security.MessageDigest
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * ArtifactManager — manages generated files, code outputs, and workspace artifacts.
 *
 * Artifacts are stored under `<filesDir>/workspace/artifacts/<sessionId>/`.
 * Each artifact has a type, version history, and preview capability.
 *
 * Integrates with:
 *  - [SandboxManager] for sandbox-generated files
 *  - [AgentActivityBus] for user-visible creation events
 *  - [WorkspacePersistenceManager] for session persistence
 */
/**
 * T22: Accepts an optional [ArtifactDao] so every create/update/delete is
 * also persisted to Room — surviving process death. Call [loadPersistedArtifacts]
 * once from a coroutine on startup to restore previously-saved artifacts.
 */
class ArtifactManager(
    private val context: Context,
    private val artifactDao: ArtifactDao? = null,
    private val durableTaskManager: DurableTaskManager? = null
) {
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val TAG = "ArtifactManager"

    enum class ArtifactType(val ext: String, val emoji: String) {
        CODE_KOTLIN   ("kt",   ""),
        CODE_PYTHON   ("py",   ""),
        CODE_HTML     ("html", ""),
        CODE_JS       ("js",   ""),
        MARKDOWN      ("md",   ""),
        TEXT          ("txt",  ""),
        JSON          ("json", ""),
        SHELL_SCRIPT  ("sh",   ""),
        WEBSITE       ("html", ""),
        PRESENTATION  ("md",   ""),
        REPORT        ("md",   ""),
        AUTOMATION    ("json", ""),
        DIAGRAM       ("mmd",  ""),
        ODT           ("odt",  ""),
        ODS           ("ods",  ""),
        ODP           ("odp",  ""),
        EPUB          ("epub", ""),
        DOCX          ("docx", ""),
        XLSX          ("xlsx", ""),
        PPTX          ("pptx", ""),
        PDF           ("pdf",  ""),
        IMAGE         ("bin",  ""),
        AUDIO         ("bin",  ""),
        VIDEO         ("bin",  ""),
        ARCHIVE       ("zip",  ""),
        UNKNOWN       ("bin",  "")
    }

    data class ArtifactRevision(
        val artifactId: String,
        val version: Int,
        val filePath: String,
        val sizeBytes: Long,
        val capturedAtMs: Long
    )

    data class Artifact(
        val id:          String = UUID.randomUUID().toString().take(8),
        val sessionId:   String,
        /** Project owner. Legacy records normalize to their session ID. */
        val projectId:   String = sessionId,
        val ownerUserId: String = "anonymous",
        /** Optional durable execution owner; task implies matching run and step. */
        val taskId:      String? = null,
        val runId:       String? = null,
        val taskRunId:   String? = runId,
        val stepId:      String? = null,
        val sourceExecutionId: String? = null,
        /** Bounded identifiers, not raw tool/model requests or provider payloads. */
        val toolId:      String? = null,
        val modelId:     String? = null,
        val provenanceSummary: String = "",
        /** SHA-256 of written content, used only for integrity/evidence comparison. */
        val contentHash: String = "",
        val name:        String,
        /** MIME persisted independently from the coarse UI artifact type. */
        val mimeType:    String = "",
        /** Physical extension persisted so CSV/TSV/etc. do not become .txt after restore. */
        val physicalExtension: String = "",
        val type:        ArtifactType,
        val filePath:    String,
        val sizeBytes:   Long = 0L,
        val createdAtMs: Long = System.currentTimeMillis(),
        val updatedAtMs: Long = System.currentTimeMillis(),
        val version:     Int  = 1,
        val description: String = "",
        val agentId:     String = "",
        /** Non-null if a preview snapshot exists (e.g. first 512 chars). */
        val previewSnippet: String? = null,
        val retentionPolicy: String = ArtifactProvenance.DEFAULT_RETENTION_POLICY,
        val redactionStatus: String = ArtifactProvenance.REDACTION_APPLIED,
        val storageLocation: String = ArtifactProvenance.PRIVATE_APP_STORAGE,
    )

    private val artifacts   = ConcurrentHashMap<String, Artifact>()
    private val _allArtifacts = MutableStateFlow<List<Artifact>>(emptyList())
    val allArtifacts: StateFlow<List<Artifact>> = _allArtifacts.asStateFlow()

    // ── Write ─────────────────────────────────────────────────────────────────

    suspend fun createArtifact(
        sessionId:   String,
        name:        String,
        type:        ArtifactType,
        content:     String,
        physicalExtension: String = type.ext,
        description: String = "",
        agentId:     String = "",
        provenance: ArtifactProvenance = ArtifactProvenance(projectId = sessionId)
    ): Artifact = withContext(Dispatchers.IO) {
        val validatedProvenance = validateProvenance(sessionId, provenance)
        val safeContent = PrivacyGuard.redactForStorage(content, MAX_BINARY_ARTIFACT_BYTES.toInt())
        val contentBytes = safeContent.toByteArray(Charsets.UTF_8)
        require(contentBytes.size <= MAX_BINARY_ARTIFACT_BYTES) { "Artifact exceeds the 25MB safety limit" }
        val id      = UUID.randomUUID().toString().take(8)
        val dir     = sessionDirectory(sessionId).also { it.mkdirs() }
        val safeName = safeArtifactName(name)
        val safeExtension = physicalExtension.trim().lowercase().removePrefix(".")
        require(safeExtension.matches(Regex("[a-z0-9]{1,10}"))) { "Invalid artifact extension" }
        val physicalName = if (safeName.substringAfterLast('.', "").equals(safeExtension, ignoreCase = true)) {
            "$id-$safeName"
        } else {
            "$id-$safeName.$safeExtension"
        }
        val file    = File(dir, physicalName)
        file.writeBytes(contentBytes)

        val artifact = Artifact(
            id             = id,
            sessionId      = sessionId,
            ownerUserId    = validatedProvenance.ownerUserId,
            projectId      = validatedProvenance.projectId,
            taskId         = validatedProvenance.taskId,
            runId          = validatedProvenance.runId,
            taskRunId      = validatedProvenance.taskRunId,
            stepId         = validatedProvenance.stepId,
            sourceExecutionId = validatedProvenance.sourceExecutionId,
            toolId         = validatedProvenance.toolId,
            modelId        = validatedProvenance.modelId,
            provenanceSummary = validatedProvenance.summary,
            contentHash    = sha256(contentBytes),
            name           = safeName,
            mimeType       = mimeTypeForExtension(safeExtension),
            physicalExtension = safeExtension,
            type           = type,
            filePath       = file.absolutePath,
            sizeBytes      = file.length(),
            description    = PrivacyGuard.redactForStorage(description, 480),
            agentId        = agentId,
            previewSnippet = safeContent.take(512),
            retentionPolicy = validatedProvenance.retentionPolicy,
            redactionStatus = validatedProvenance.redactionStatus,
            storageLocation = validatedProvenance.storageLocation,
        )
        artifacts[id] = artifact
        publishAll()
        artifactDao?.insert(artifact.toEntity())
        ExecutionTraceGateway.emit(
            "${type.emoji} Artifact created: $name (${file.length() / 1024}KB)",
            ActivityCategory.SANDBOX,
            machineTag = "file_created",
        )
        Log.i(TAG, "Artifact created: $name at ${file.absolutePath}")
        artifact
    }

    /** Stores a generated or transformed binary without decoding it as text. */
    suspend fun createBinaryArtifact(
        sessionId: String,
        name: String,
        type: ArtifactType,
        bytes: ByteArray,
        mimeType: String,
        description: String = "",
        agentId: String = "",
        provenance: ArtifactProvenance = ArtifactProvenance(projectId = sessionId),
    ): Artifact = withContext(Dispatchers.IO) {
        require(bytes.size <= MAX_BINARY_ARTIFACT_BYTES) { "Artifact exceeds the 25MB safety limit" }
        require(type in setOf(ArtifactType.ODT, ArtifactType.ODS, ArtifactType.ODP, ArtifactType.EPUB, ArtifactType.DOCX, ArtifactType.XLSX, ArtifactType.PPTX, ArtifactType.PDF, ArtifactType.IMAGE, ArtifactType.AUDIO, ArtifactType.VIDEO, ArtifactType.ARCHIVE)) {
            "Binary artifact type is not permitted"
        }
        require(contentTypeMatches(type, mimeType, bytes)) { "Artifact content does not match its declared type" }
        // Document and archive types must also be structurally valid, not merely start with the right signature.
        if (type in FORMAT_VERIFIED_TYPES) verifyDocumentFormat(safeArtifactName(name), type, mimeType, bytes)
        val validatedProvenance = validateProvenance(sessionId, provenance)
        val id = UUID.randomUUID().toString().take(8)
        val dir = sessionDirectory(sessionId).also { it.mkdirs() }
        val safeName = safeArtifactName(name)
        val file = File(dir, "$id-$safeName")
        file.writeBytes(bytes)
        val artifact = Artifact(
            id = id, sessionId = sessionId, projectId = validatedProvenance.projectId,
            ownerUserId = validatedProvenance.ownerUserId,
            taskId = validatedProvenance.taskId, runId = validatedProvenance.runId, taskRunId = validatedProvenance.taskRunId,
            stepId = validatedProvenance.stepId, sourceExecutionId = validatedProvenance.sourceExecutionId,
            toolId = validatedProvenance.toolId, modelId = validatedProvenance.modelId,
            provenanceSummary = validatedProvenance.summary, contentHash = sha256(bytes), name = safeName,
            mimeType = mimeType.trim().substringBefore(';').lowercase().ifBlank { "application/octet-stream" },
            physicalExtension = safeName.substringAfterLast('.', type.ext).lowercase(),
            type = type, filePath = file.absolutePath, sizeBytes = file.length(), description = "${PrivacyGuard.redactForStorage(description, 480)} [$mimeType]",
            agentId = agentId, previewSnippet = null,
            retentionPolicy = validatedProvenance.retentionPolicy,
            redactionStatus = "uninspected_binary",
            storageLocation = validatedProvenance.storageLocation,
        )
        artifacts[id] = artifact
        publishAll()
        artifactDao?.insert(artifact.toEntity())
        ExecutionTraceGateway.emit("Artifact created: $safeName (${file.length() / 1024}KB)", ActivityCategory.SANDBOX, machineTag = "file_created")
        artifact
    }

    /** Stable in-app link; it never exposes the private filesystem path. */
    fun internalLink(id: String): String = "airi://artifact/${Uri.encode(id)}"

    /** Share/download URI scoped by the app FileProvider. */
    fun downloadUri(id: String): Uri? {
        val artifact = artifacts[id] ?: return null
        return downloadUriForArtifact(artifact)
    }

    /** Share/open URI at the same project ownership boundary as preview reads. */
    fun downloadUriForProject(id: String, projectId: String): Uri? {
        val artifact = getArtifactForProject(id, projectId) ?: return null
        return downloadUriForArtifact(artifact)
    }

    /** Share/open URI only after both project and user ownership have been checked. */
    fun downloadUriForOwner(id: String, projectId: String, ownerUserId: String): Uri? {
        val artifact = artifacts[id]?.takeIf { it.projectId == projectId && it.ownerUserId == ownerUserId }
            ?: return null
        return downloadUriForArtifact(artifact)
    }

    private fun downloadUriForArtifact(artifact: Artifact): Uri? {
        val file = File(artifact.filePath)
        if (!file.isFile || !file.canonicalPath.startsWith(File(context.filesDir, "workspace/artifacts").canonicalPath + File.separator)) return null
        return runCatching { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file) }.getOrNull()
    }

    suspend fun updateArtifact(id: String, newContent: String): Artifact? = withContext(Dispatchers.IO) {
        val existing = artifacts[id] ?: return@withContext null
        val file = File(existing.filePath)
        if (!file.exists()) return@withContext null
        val safeContent = PrivacyGuard.redactForStorage(newContent, MAX_BINARY_ARTIFACT_BYTES.toInt())
        val contentBytes = safeContent.toByteArray(Charsets.UTF_8)
        require(contentBytes.size <= MAX_BINARY_ARTIFACT_BYTES) { "Artifact exceeds the 25MB safety limit" }
        val history = historyFile(existing, existing.version).also { it.parentFile?.mkdirs() }
        file.copyTo(history, overwrite = true)
        pruneHistory(existing)
        file.writeBytes(contentBytes)
        val updated = existing.copy(
            sizeBytes      = file.length(),
            contentHash    = sha256(contentBytes),
            updatedAtMs    = System.currentTimeMillis(),
            version        = existing.version + 1,
            previewSnippet = safeContent.take(512),
            redactionStatus = ArtifactProvenance.REDACTION_APPLIED,
        )
        artifacts[id] = updated
        publishAll()
        artifactDao?.update(updated.toEntity())
        ExecutionTraceGateway.emit(
            "Artifact updated: ${updated.name}",
            ActivityCategory.SANDBOX,
            machineTag = "file_created",
        )
        updated
    }

    /** Updates a packaged artifact without decoding OOXML/ODF/media bytes as UTF-8. */
    suspend fun updateBinaryArtifact(id: String, bytes: ByteArray): Artifact? = withContext(Dispatchers.IO) {
        require(bytes.size <= MAX_BINARY_ARTIFACT_BYTES) { "Artifact exceeds the 25MB safety limit" }
        val existing = artifacts[id] ?: return@withContext null
        require(contentTypeMatches(existing.type, existing.mimeType, bytes)) { "Artifact content does not match its declared type" }
        if (existing.type in FORMAT_VERIFIED_TYPES) verifyDocumentFormat(existing.name, existing.type, existing.mimeType, bytes)
        val file = File(existing.filePath)
        if (!file.exists()) return@withContext null
        val history = historyFile(existing, existing.version).also { it.parentFile?.mkdirs() }
        file.copyTo(history, overwrite = true)
        pruneHistory(existing)
        file.writeBytes(bytes)
        val updated = existing.copy(
            sizeBytes = file.length(),
            updatedAtMs = System.currentTimeMillis(),
            version = existing.version + 1,
            contentHash = sha256(bytes),
            previewSnippet = null,
        )
        artifacts[id] = updated
        publishAll()
        artifactDao?.update(updated.toEntity())
        ExecutionTraceGateway.emit("Artifact updated: ${updated.name}", ActivityCategory.SANDBOX, machineTag = "file_created")
        updated
    }

    // ── Read ──────────────────────────────────────────────────────────────────

    fun getArtifact(id: String): Artifact? = artifacts[id]

    /** Verifies the physical file and its recorded size/hash before success is reported. */
    suspend fun verifyArtifact(id: String): Boolean = withContext(Dispatchers.IO) {
        val artifact = artifacts[id] ?: return@withContext false
        if (artifact.sizeBytes !in 0..MAX_BINARY_ARTIFACT_BYTES || artifact.contentHash.isBlank()) return@withContext false
        val originalFile = File(artifact.filePath)
        if (java.nio.file.Files.isSymbolicLink(originalFile.toPath())) return@withContext false
        val file = runCatching { originalFile.canonicalFile }.getOrNull() ?: return@withContext false
        val root = File(context.filesDir, "workspace/artifacts").canonicalFile
        val sessionRoot = runCatching { sessionDirectory(artifact.sessionId).canonicalFile }.getOrNull()
            ?: return@withContext false
        if (!file.isFile || file.parentFile?.canonicalFile != sessionRoot ||
            !file.path.startsWith(root.path + File.separator) || file.length() != artifact.sizeBytes
        ) return@withContext false
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@withContext false
        bytes.size.toLong() == artifact.sizeBytes && bytes.size.toLong() <= MAX_BINARY_ARTIFACT_BYTES &&
            sha256(bytes) == artifact.contentHash
    }

    /**
     * Binds a freshly generated, session-owned artifact to the running durable step that produced it.
     * The task link is committed first: a crash before the metadata update leaves a valid
     * session-owned artifact, while the opposite order would hide it on the next restore.
     */
    suspend fun bindExecution(
        artifactId: String,
        taskId: String,
        taskRunId: String,
        stepId: String,
        sourceExecutionId: String? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val artifact = artifacts[artifactId] ?: return@withContext false
        val manager = durableTaskManager ?: return@withContext false
        val source = sourceExecutionId?.takeIf { it.isNotBlank() }
        val provenance = ArtifactProvenance(
            projectId = artifact.projectId, ownerUserId = artifact.ownerUserId,
            taskId = taskId, runId = taskRunId, stepId = stepId, sourceExecutionId = source,
        )
        if (artifact.taskId != null || !provenance.isWellFormed()) return@withContext false
        if (!manager.linkArtifact(taskId, artifactId, taskRunId, stepId)) return@withContext false
        val bound = artifact.copy(
            taskId = taskId, runId = taskRunId, taskRunId = taskRunId, stepId = stepId,
            sourceExecutionId = source,
        )
        artifactDao?.update(bound.toEntity())
        artifacts[artifactId] = bound
        publishAll()
        true
    }

    fun forSession(sessionId: String): List<Artifact> =
        artifacts.values.filter { it.sessionId == sessionId }.sortedByDescending { it.updatedAtMs }

    /** Project-scoped read boundary. Callers must not use an ID alone across projects. */
    fun forProject(projectId: String): List<Artifact> =
        artifacts.values.filter { it.projectId == projectId }.sortedByDescending { it.updatedAtMs }

    fun getArtifactForProject(id: String, projectId: String): Artifact? =
        artifacts[id]?.takeIf { it.projectId == projectId }

    suspend fun readContentForProject(id: String, projectId: String): String? = withContext(Dispatchers.IO) {
        val artifact = getArtifactForProject(id, projectId) ?: return@withContext null
        if (!verifyArtifact(id)) return@withContext null
        runCatching { File(artifact.filePath).readText(Charsets.UTF_8) }.getOrNull()
    }

    /** Passive GenUI reader: project ownership, bounded size, canonical path and digest are mandatory. */
    suspend fun readVerifiedTextForProject(
        id: String,
        projectId: String,
        maxBytes: Int = MAX_GENUI_TEXT_PREVIEW_BYTES,
    ): VerifiedTextArtifact? = withContext(Dispatchers.IO) {
        if (projectId.isBlank() || maxBytes !in 1..MAX_GENUI_TEXT_PREVIEW_BYTES) return@withContext null
        val artifact = getArtifactForProject(id, projectId) ?: return@withContext null
        if (artifact.type in BINARY_ARTIFACT_TYPES || artifact.sizeBytes !in 0..maxBytes.toLong() ||
            artifact.contentHash.isBlank() || artifact.taskId != null && (artifact.runId.isNullOrBlank() || artifact.stepId.isNullOrBlank())
        ) return@withContext null
        val originalFile = File(artifact.filePath)
        if (java.nio.file.Files.isSymbolicLink(originalFile.toPath())) return@withContext null
        val file = runCatching { originalFile.canonicalFile }.getOrNull() ?: return@withContext null
        val root = File(context.filesDir, "workspace/artifacts").canonicalFile
        val expectedSessionRoot = runCatching { sessionDirectory(artifact.sessionId).canonicalFile }.getOrNull()
            ?: return@withContext null
        if (!file.isFile || file.parentFile?.canonicalFile != expectedSessionRoot ||
            !file.path.startsWith(root.path + File.separator) || file.length() != artifact.sizeBytes
        ) return@withContext null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@withContext null
        if (bytes.size > maxBytes || bytes.size.toLong() != artifact.sizeBytes || sha256(bytes) != artifact.contentHash) return@withContext null
        val text = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        }.getOrNull() ?: return@withContext null
        VerifiedTextArtifact(artifact, text)
    }

    data class VerifiedTextArtifact(val artifact: Artifact, val text: String)

    suspend fun readContent(id: String): String? = withContext(Dispatchers.IO) {
        val artifact = artifacts[id] ?: return@withContext null
        if (!verifyArtifact(id)) return@withContext null
        runCatching { File(artifact.filePath).readText(Charsets.UTF_8) }.getOrNull()
    }

    fun listVersions(id: String, projectId: String? = null): List<ArtifactRevision> {
        val artifact = artifacts[id] ?: return emptyList()
        if (projectId != null && artifact.projectId != projectId) return emptyList()
        val directory = historyDirectory(artifact)
        val archived = directory.listFiles()
            ?.mapNotNull { file ->
                VERSION_PATTERN.matchEntire(file.name)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { version ->
                    ArtifactRevision(id, version, file.absolutePath, file.length(), file.lastModified())
                }
            }
            .orEmpty()
        val current = ArtifactRevision(id, artifact.version, artifact.filePath, artifact.sizeBytes, artifact.updatedAtMs)
        return (archived + current).distinctBy { it.version }.sortedByDescending { it.version }
    }

    suspend fun restoreVersion(id: String, version: Int, projectId: String? = null): Artifact? = withContext(Dispatchers.IO) {
        val artifact = artifacts[id] ?: return@withContext null
        if (projectId != null && artifact.projectId != projectId) return@withContext null
        if (version == artifact.version) return@withContext artifact
        val snapshot = historyFile(artifact, version)
        val historyRoot = historyDirectory(artifact).canonicalFile
        val safeSnapshot = runCatching { snapshot.canonicalFile }.getOrNull()
            ?: return@withContext null
        if (!snapshot.isFile || java.nio.file.Files.isSymbolicLink(snapshot.toPath()) ||
            safeSnapshot.parentFile != historyRoot ||
            !safeSnapshot.path.startsWith(historyRoot.path + File.separator)
        ) return@withContext null
        val binaryTypes = setOf(
            ArtifactType.ODT, ArtifactType.ODS, ArtifactType.ODP, ArtifactType.EPUB,
            ArtifactType.DOCX, ArtifactType.XLSX, ArtifactType.PPTX, ArtifactType.PDF, ArtifactType.IMAGE,
            ArtifactType.AUDIO, ArtifactType.VIDEO, ArtifactType.ARCHIVE,
        )
        if (artifact.type in binaryTypes) {
            val bytes = runCatching { snapshot.readBytes() }.getOrNull()
                ?: return@withContext null
            val restored = updateBinaryArtifact(id, bytes) ?: return@withContext null
            if (restored.sizeBytes != bytes.size.toLong() || restored.contentHash != sha256(bytes)) {
                return@withContext null
            }
            restored
        } else {
            val restoredContent = runCatching { snapshot.readText(Charsets.UTF_8) }.getOrNull()
                ?: return@withContext null
            val restored = updateArtifact(id, restoredContent) ?: return@withContext null
            if (restored.sizeBytes != restoredContent.toByteArray(Charsets.UTF_8).size.toLong() ||
                restored.contentHash != sha256(restoredContent)
            ) return@withContext null
            restored
        }
    }

    // ── Delete ────────────────────────────────────────────────────────────────

    /**
     * Wipe ALL artifacts across every session — in-memory state and disk files.
     *
     * Called exclusively by [com.airi.assistant.domain.auth.DataDeletionCoordinator]
     * during GDPR account deletion (Step 4 — FILESYSTEM_WIPE).
     *
     * ── Scope ──────────────────────────────────────────────────────────────────
     * This method handles two of the three artifact data layers:
     *   Layer 1 (in-memory) — [artifacts] ConcurrentHashMap is cleared and the
     *     [allArtifacts] StateFlow is updated to an empty list.
     *   Layer 2 (disk)      — the entire <filesDir>/workspace/artifacts/ directory
     *     is deleted recursively, removing all session subdirectories and files.
     *
     * Layer 3 (Room) is intentionally excluded: the Room [workspace_artifact]
     * table is wiped atomically in the same deletion workflow by
     * [com.airi.assistant.memory.repository.StorageRepository.deleteAllData]
     * (Step 3 — ROOM_DATA_WIPE). Duplicating the Room wipe here would mean the
     * DAO call runs outside the cross-table transaction. The coordinator's step
     * ordering guarantees the Room wipe completes before this method runs.
     *
     * ── Idempotency ────────────────────────────────────────────────────────────
     * Safe to call on an already-empty manager: clearing an empty map and
     * calling [File.deleteRecursively] on a nonexistent directory are both no-ops.
     */
    suspend fun deleteAll() = withContext(Dispatchers.IO) {
        artifacts.clear()
        publishAll()
        val artifactsRoot = File(context.filesDir, "workspace/artifacts")
        val deleted = artifactsRoot.deleteRecursively()
        Log.i(TAG, "AIRI GDPR_ARTIFACT_WIPE_COMPLETE deleted=$deleted path=${artifactsRoot.absolutePath}")
    }

    fun deleteArtifact(id: String) {
        val artifact = artifacts.remove(id) ?: return
        File(artifact.filePath).delete()
        publishAll()
        ioScope.launch { artifactDao?.deleteById(id) }
    }

    /** Deletes only when both project and user ownership match the artifact. */
    fun deleteArtifactForOwner(id: String, projectId: String, ownerUserId: String): Boolean {
        val artifact = artifacts[id] ?: return false
        if (artifact.projectId != projectId || artifact.ownerUserId != ownerUserId) return false
        deleteArtifact(id)
        return true
    }

    fun deleteSession(sessionId: String) {
        val keys = artifacts.values.filter { it.sessionId == sessionId }.map { it.id }
        keys.forEach { deleteArtifact(it) }
        runCatching { sessionDirectory(sessionId).deleteRecursively() }
        ioScope.launch { artifactDao?.deleteForSession(sessionId) }
    }

    /**
     * T22: Restore previously-persisted artifacts from Room on startup.
     * Call once from a coroutine after the ViewModel or Application initializes.
     * Entities whose backing files no longer exist are silently skipped.
     */
    suspend fun loadPersistedArtifacts() = withContext(Dispatchers.IO) {
        val dao = artifactDao ?: return@withContext
        runCatching {
            // Task-owned rows are checked against durable tasks, which load asynchronously.
            durableTaskManager?.awaitPersistenceReady()
            val artifactsRoot = File(context.filesDir, "workspace/artifacts").canonicalFile
            dao.getAll().forEach { entity ->
                val provenance = ArtifactProvenance(
                    projectId = entity.projectId.ifBlank { entity.sessionId },
                    ownerUserId = entity.ownerUserId.ifBlank { "anonymous" },
                    taskId = entity.taskId,
                    runId = entity.runId,
                    taskRunId = entity.taskRunId ?: entity.runId,
                    stepId = entity.stepId,
                    sourceExecutionId = entity.sourceExecutionId,
                    toolId = entity.toolId,
                    modelId = entity.modelId,
                    summary = entity.provenanceSummary,
                    retentionPolicy = entity.retentionPolicy,
                    redactionStatus = entity.redactionStatus,
                    storageLocation = entity.storageLocation,
                )
                if (!isSafeStorageId(entity.sessionId) || !isPersistedProvenanceOwned(entity.id, entity.sessionId, provenance)) return@forEach
                val file = runCatching { File(entity.filePath).canonicalFile }.getOrNull() ?: return@forEach
                val sessionRoot = runCatching { sessionDirectory(entity.sessionId).canonicalFile }.getOrNull()
                    ?: return@forEach
                if (!file.isFile || file.parentFile?.canonicalFile != sessionRoot ||
                    !file.canonicalPath.startsWith(artifactsRoot.canonicalPath + File.separator)) return@forEach
                val actualSize = file.length()
                if (actualSize > MAX_BINARY_ARTIFACT_BYTES) return@forEach
                val actualHash = sha256(file.readBytes())
                val storedHash = entity.contentHash.trim()
                if (storedHash.isNotEmpty() && (entity.sizeBytes != actualSize || actualHash != storedHash)) return@forEach
                val artifact = entity.toArtifact().let { restored ->
                    if (storedHash.isEmpty()) {
                        // Legacy rows predate integrity metadata: adopt the bounded file's actual
                        // size and digest so subsequent verification is integrity-checked.
                        restored.copy(sizeBytes = actualSize, contentHash = actualHash)
                            .also { upgraded -> runCatching { dao.update(upgraded.toEntity()) } }
                    } else restored
                }
                artifacts[artifact.id] = artifact
            }
            publishAll()
            Log.i(TAG, "Restored ${artifacts.size} artifact(s) from Room")
        }.onFailure { e -> Log.w(TAG, "loadPersistedArtifacts failed: ${e.message}") }
    }

    /**
     * Enforces project and durable task ownership before any artifact file is
     * written. Unscoped legacy artifacts remain supported only when their
     * session/project identity is identical.
     */
    private fun validateProvenance(sessionId: String, provenance: ArtifactProvenance): ArtifactProvenance {
        require(isSafeStorageId(sessionId) && provenance.isWellFormed() && provenance.projectId == sessionId) {
            "Artifact provenance is malformed, sensitive, or outside its active workspace session"
        }
        val taskId = provenance.taskId ?: return provenance
        val task = durableTaskManager?.getTask(taskId)
            ?: throw IllegalArgumentException("Task-owned artifact requires an active durable task")
        require(task.projectId == provenance.projectId) { "Artifact task does not belong to project" }
        require(task.currentRunId == provenance.runId) { "Artifact run does not match active task run" }
        require(
            task.plan.any { step ->
                step.id == provenance.stepId &&
                    step.runId == provenance.runId &&
                    step.status == com.airi.assistant.agent.durable.TaskStepStatus.RUNNING
            }
        ) { "Artifact step does not match an active task step" }
        return provenance
    }

    /** A session id becomes a directory name; separators, dot segments, and unicode are rejected. */
    private fun isSafeStorageId(value: String): Boolean =
        value.length in 1..128 && STORAGE_ID.matches(value) && value != "." && value != ".."

    private fun sessionDirectory(sessionId: String): File {
        require(isSafeStorageId(sessionId)) { "Invalid artifact session id" }
        val root = File(context.filesDir, "workspace/artifacts").canonicalFile
        val directory = File(root, sessionId).canonicalFile
        require(directory.parentFile == root) { "Artifact session escapes storage root" }
        return directory
    }

    /** Re-check durable coordinates and the task's artifact link when restoring Room metadata. */
    private fun isPersistedProvenanceOwned(
        artifactId: String,
        sessionId: String,
        provenance: ArtifactProvenance,
    ): Boolean {
        if (provenance.taskId == null) return provenance.isOwnedBy(sessionId)
        val task = durableTaskManager?.getTask(provenance.taskId) ?: return false
        // The artifact workspace is scoped by chat session, while a task may belong to a user project
        // (or none). Ownership is proven by the task's own link plus the exact run and step.
        if (artifactId !in task.artifactIds) return false
        return task.runs.any { run ->
            run.id == provenance.runId && run.taskId == task.id &&
                run.projectId == task.projectId &&
                run.missionId == (task.missionId ?: task.id) &&
                provenance.isOwnedBy(sessionId, task.id, run.id, provenance.stepId) &&
                task.plan.any { step -> step.id == provenance.stepId && step.runId == run.id }
        }
    }

    private fun sha256(value: String): String = sha256(value.toByteArray(Charsets.UTF_8))

    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value)
        .joinToString("") { byte -> "%02x".format(byte) }

    private fun contentTypeMatches(type: ArtifactType, mimeType: String, bytes: ByteArray): Boolean {
        val mime = mimeType.substringBefore(';').trim().lowercase()
        return when (type) {
            ArtifactType.PDF -> mime == "application/pdf" && bytes.size >= 5 && bytes.copyOfRange(0, 5).toString(Charsets.US_ASCII) == "%PDF-"
            ArtifactType.IMAGE -> mime.startsWith("image/") && (
                bytes.copyOfRange(0, minOf(bytes.size, 8)).contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) ||
                    (bytes.size >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() && bytes[2] == 0xff.toByte())
                )
            ArtifactType.AUDIO -> mime.startsWith("audio/") && (
                bytes.startsWithAscii("ID3") || bytes.startsWithAscii("RIFF") || bytes.startsWithAscii("OggS") ||
                    // MPEG-4 audio (what processAudio writes) and MP3 streams without an ID3 tag.
                    (mime == "audio/mp4" && bytes.size >= 8 && bytes.copyOfRange(4, 8).toString(Charsets.US_ASCII) == "ftyp") ||
                    (mime == "audio/mpeg" && bytes.size >= 2 && bytes[0] == 0xff.toByte() && (bytes[1].toInt() and 0xe0) == 0xe0)
                )
            ArtifactType.VIDEO -> mime.startsWith("video/") && bytes.size >= 8 && bytes.copyOfRange(4, 8).toString(Charsets.US_ASCII) == "ftyp"
            ArtifactType.ODT, ArtifactType.ODS, ArtifactType.ODP, ArtifactType.EPUB, ArtifactType.DOCX, ArtifactType.XLSX, ArtifactType.PPTX, ArtifactType.ARCHIVE ->
                (mime == "application/zip" || mime.endsWith("+zip") || mime.startsWith("application/vnd.openxmlformats-officedocument.") || mime.startsWith("application/vnd.oasis.opendocument.") || type == ArtifactType.ARCHIVE) &&
                    bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
            else -> false
        }
    }

    private fun verifyDocumentFormat(fileName: String, type: ArtifactType, mimeType: String, bytes: ByteArray) {
        val named = if (fileName.substringAfterLast('.', "").isEmpty()) "$fileName.${type.ext}" else fileName
        ArtifactFormatVerifier.verify(named, mimeType, bytes).requireValid()
    }

    private fun ByteArray.startsWithAscii(prefix: String): Boolean = size >= prefix.length &&
        copyOfRange(0, prefix.length).toString(Charsets.US_ASCII) == prefix

    private fun historyDirectory(artifact: Artifact): File =
        File(File(artifact.filePath).parentFile, ".history/${artifact.id}")

    private fun historyFile(artifact: Artifact, version: Int): File =
        File(historyDirectory(artifact), "version-$version.${artifact.physicalExtension.ifBlank { artifact.type.ext }}")

    /** Version history is derived evidence, not an unbounded second artifact. */
    private fun pruneHistory(artifact: Artifact) {
        val files = historyDirectory(artifact).listFiles()
            ?.filter { it.isFile && VERSION_PATTERN.matches(it.name) }
            ?.sortedByDescending { VERSION_PATTERN.matchEntire(it.name)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1 }
            ?: return
        var total = files.sumOf { it.length() }
        files.drop(MAX_HISTORY_VERSIONS).forEach { candidate ->
            val size = candidate.length()
            if (candidate.delete()) total -= size
        }
        files.asReversed().forEach { candidate ->
            val size = candidate.length()
            if (total > MAX_HISTORY_BYTES && candidate.delete()) total -= size
        }
        if (historyDirectory(artifact).listFiles().orEmpty().isEmpty()) historyDirectory(artifact).delete()
    }

    /**
     * Sanitizes to `[A-Za-z0-9._-]` while always keeping the extension. A name made only of non-ASCII letters
     * (for example an Arabic title) used to collapse to just "pdf"; it is now "artifact.pdf".
     */
    private fun safeArtifactName(value: String): String {
        val trimmed = value.trim()
        val extension = trimmed.substringAfterLast('.', "").replace(Regex("[^A-Za-z0-9]+"), "").lowercase().take(10)
        val stemSource = if (extension.isNotEmpty() && trimmed.contains('.')) trimmed.substringBeforeLast('.') else trimmed
        val stem = stemSource
            // Keep letters of every script (Arabic names used to collapse to "artifact").
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}._-]+"), "_")
            .trim('.', '_', '-')
            .take(MAX_ARTIFACT_NAME_CHARS)
            // File systems limit names by bytes (255), not characters.
            .let { var s = it; while (s.toByteArray(Charsets.UTF_8).size > 200) s = s.dropLast(1); s }
            .ifBlank { "artifact" }
        return if (extension.isNotEmpty() && trimmed.contains('.')) "$stem.$extension" else stem
    }

    private fun publishAll() {
        _allArtifacts.value = artifacts.values.sortedByDescending { it.updatedAtMs }
    }

    // ── Entity mapping helpers ─────────────────────────────────────────────────

    private fun Artifact.toEntity() = ArtifactEntity(
        id             = id,
        sessionId      = sessionId,
        projectId      = projectId,
        ownerUserId    = ownerUserId,
        taskId         = taskId,
        runId          = runId,
        taskRunId      = taskRunId,
        stepId         = stepId,
        sourceExecutionId = sourceExecutionId,
        toolId         = toolId,
        modelId        = modelId,
        provenanceSummary = provenanceSummary,
        contentHash    = contentHash,
        name           = name,
        mimeType       = mimeType,
        physicalExtension = physicalExtension,
        typeName       = type.name,
        filePath       = filePath,
        sizeBytes      = sizeBytes,
        createdAtMs    = createdAtMs,
        updatedAtMs    = updatedAtMs,
        version        = version,
        description    = description,
        agentId        = agentId,
        previewSnippet = previewSnippet,
        retentionPolicy = retentionPolicy,
        redactionStatus = redactionStatus,
        storageLocation = storageLocation,
    )

    private fun ArtifactEntity.toArtifact() = Artifact(
        id             = id,
        sessionId      = sessionId,
        projectId      = projectId.ifBlank { sessionId },
        ownerUserId    = ownerUserId.ifBlank { "anonymous" },
        taskId         = taskId,
        runId          = runId,
        taskRunId      = taskRunId ?: runId,
        stepId         = stepId,
        sourceExecutionId = sourceExecutionId,
        toolId         = toolId,
        modelId        = modelId,
        provenanceSummary = provenanceSummary,
        contentHash    = contentHash,
        name           = name,
        mimeType       = mimeType.ifBlank { mimeTypeForExtension(name.substringAfterLast('.', typeName.lowercase())) },
        physicalExtension = physicalExtension.ifBlank { name.substringAfterLast('.', "").ifBlank { runCatching { ArtifactType.valueOf(typeName).ext }.getOrDefault(ArtifactType.UNKNOWN.ext) } },
        type           = runCatching { ArtifactType.valueOf(typeName) }.getOrDefault(ArtifactType.UNKNOWN),
        filePath       = filePath,
        sizeBytes      = sizeBytes,
        createdAtMs    = createdAtMs,
        updatedAtMs    = updatedAtMs,
        version        = version,
        description    = description,
        agentId        = agentId,
        previewSnippet = previewSnippet,
        retentionPolicy = retentionPolicy,
        redactionStatus = redactionStatus,
        storageLocation = storageLocation,
    )

    companion object {
        const val MAX_ARTIFACT_NAME_CHARS = 80
        const val MAX_BINARY_ARTIFACT_BYTES = 25L * 1024L * 1024L
        const val MAX_HISTORY_VERSIONS = 10
        const val MAX_HISTORY_BYTES = 50L * 1024L * 1024L
        const val MAX_GENUI_TEXT_PREVIEW_BYTES = 256 * 1024
        private val STORAGE_ID = Regex("[A-Za-z0-9_-]{1,128}")
        private val BINARY_ARTIFACT_TYPES = setOf(
            ArtifactType.ODT, ArtifactType.ODS, ArtifactType.ODP, ArtifactType.EPUB,
            ArtifactType.DOCX, ArtifactType.XLSX, ArtifactType.PPTX, ArtifactType.PDF, ArtifactType.IMAGE,
            ArtifactType.AUDIO, ArtifactType.VIDEO, ArtifactType.ARCHIVE, ArtifactType.UNKNOWN,
        )
        private val FORMAT_VERIFIED_TYPES = setOf(
            ArtifactType.ODT, ArtifactType.ODS, ArtifactType.ODP, ArtifactType.EPUB,
            ArtifactType.DOCX, ArtifactType.XLSX, ArtifactType.PPTX, ArtifactType.PDF, ArtifactType.ARCHIVE,
        )
        val VERSION_PATTERN = Regex("version-(\\d+)\\.[A-Za-z0-9]+")

        private fun mimeTypeForExtension(extension: String): String = when (extension.lowercase().removePrefix(".")) {
            "md" -> "text/markdown"
            "csv" -> "text/csv"
            "tsv" -> "text/tab-separated-values"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "html", "htm" -> "text/html"
            "yaml", "yml" -> "application/yaml"
            "log", "txt", "kt", "py", "js", "sh" -> "text/plain"
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "odt" -> "application/vnd.oasis.opendocument.text"
            "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
            "odp" -> "application/vnd.oasis.opendocument.presentation"
            "epub" -> "application/epub+zip"
            "zip" -> "application/zip"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "mp3", "m4a", "wav", "ogg" -> "audio/*"
            "mp4", "webm", "mov" -> "video/*"
            else -> "application/octet-stream"
        }
    }
}
