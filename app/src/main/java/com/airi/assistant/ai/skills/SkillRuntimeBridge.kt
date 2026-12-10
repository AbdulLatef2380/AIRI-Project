package com.airi.assistant.ai.skills

import com.airi.assistant.agent.workspace.SandboxWorkspace
import com.airi.assistant.workspace.ArtifactManager

/**
 * Capabilities explicitly granted to a skill for one sandboxed invocation.
 *
 * The bridge deliberately exposes bounded operations instead of Context,
 * ServiceLocator, or raw filesystem/runtime objects. A missing capability is
 * represented by a null operation and must be treated as unavailable.
 */
class SkillRuntimeBridge(
    private val workspace: SandboxWorkspace,
    private val terminalExecutor: (suspend (String) -> String)? = null,
    private val fileReader: (suspend (String) -> String?)? = null,
    private val fileWriter: (suspend (String, String) -> Boolean)? = null,
    private val artifactWriter: (suspend (String, String, ArtifactManager.ArtifactType) -> ArtifactManager.Artifact?)? = null,
    private val capabilities: Set<SkillRuntimeCapability> = SkillRuntimeCapability.values().toSet(),
) {
    fun workspace(): SandboxWorkspace {
        if (SkillRuntimeCapability.WORKSPACE !in capabilities) unavailable("workspace")
        return workspace
    }

    fun scopedTo(allowed: Set<SkillRuntimeCapability>): SkillRuntimeBridge = SkillRuntimeBridge(
        workspace = workspace,
        terminalExecutor = terminalExecutor.takeIf { SkillRuntimeCapability.TERMINAL in allowed && SkillRuntimeCapability.TERMINAL in capabilities },
        fileReader = fileReader.takeIf { SkillRuntimeCapability.FILE_READ in allowed && SkillRuntimeCapability.FILE_READ in capabilities },
        fileWriter = fileWriter.takeIf { SkillRuntimeCapability.FILE_WRITE in allowed && SkillRuntimeCapability.FILE_WRITE in capabilities },
        artifactWriter = artifactWriter.takeIf { SkillRuntimeCapability.ARTIFACT_WRITE in allowed && SkillRuntimeCapability.ARTIFACT_WRITE in capabilities },
        capabilities = allowed intersect capabilities,
    )

    /** Readiness check used before a skill is admitted; execution methods remain fail-closed. */
    fun supportsAll(required: Set<SkillRuntimeCapability>): Boolean = required.all { it in capabilities }
    suspend fun executeTerminal(command: String): String =
        terminalExecutor?.invoke(command) ?: unavailable("terminal")

    suspend fun readFile(path: String): String? =
        fileReader?.invoke(path) ?: unavailable("file_read")

    suspend fun writeFile(path: String, content: String): Boolean =
        fileWriter?.invoke(path, content) ?: unavailable("file_write")

    suspend fun writeArtifact(
        name: String,
        content: String,
        type: ArtifactManager.ArtifactType = ArtifactManager.ArtifactType.TEXT,
    ): ArtifactManager.Artifact? = artifactWriter?.invoke(name, content, type)
        ?: unavailable("artifact_write")

    private fun unavailable(capability: String): Nothing =
        throw SkillRuntimeCapabilityException("Skill runtime capability unavailable: $capability")

    class SkillRuntimeCapabilityException(message: String) : SecurityException(message)
}

/** Manifest-declarable capabilities; absence means the operation is unavailable. */
enum class SkillRuntimeCapability {
    WORKSPACE,
    TERMINAL,
    FILE_READ,
    FILE_WRITE,
    ARTIFACT_WRITE,
}
