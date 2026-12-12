package com.airi.assistant.memory.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * ArtifactEntity — Room entity for persisting [com.airi.assistant.workspace.ArtifactManager.Artifact]
 * metadata across process restarts.
 *
 * The file content itself is stored on disk under
 * `<filesDir>/workspace/artifacts/<sessionId>/<name>.<ext>`.
 * This table stores only the metadata (ID, path, type, timestamps) so the
 * artifact list can be reconstructed without scanning the filesystem.
 *
 * ── Part of AiriDatabase v5 migration (ask 26) ──────────────────────
 */
@Entity(
    tableName = "workspace_artifact",
    indices = [
        Index("sessionId"),
        Index("projectId"),
        Index(value = ["projectId", "taskId", "runId", "stepId"]),
        Index("createdAtMs"),
        // Added by MIGRATION_24_25 and required by the provenance queries.
        Index("ownerUserId"),
        Index("sourceExecutionId")
    ]
)
data class ArtifactEntity(
    @PrimaryKey
    val id:             String,
    val sessionId:      String,
    val projectId:      String,
    val ownerUserId:    String,
    val taskId:         String?,
    val runId:          String?,
    val taskRunId:      String?,
    val stepId:         String?,
    val sourceExecutionId: String?,
    val toolId:         String?,
    val modelId:        String?,
    val provenanceSummary: String,
    val contentHash:    String,
    val name:           String,
    val mimeType:       String,
    val physicalExtension: String,
    val typeName:       String,   // ArtifactType.name()
    val filePath:       String,
    val sizeBytes:      Long,
    val createdAtMs:    Long,
    val updatedAtMs:    Long,
    val version:        Int,
    val description:    String,
    val agentId:        String,
    val previewSnippet: String?,
    val retentionPolicy: String,
    val redactionStatus: String,
    val storageLocation: String,
)
