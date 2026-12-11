package com.airi.assistant.ui.generative

import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** File-backed persistence for validated GenUI envelopes, isolated per project. */
class GenUiDocumentStore(private val root: File) {
    fun save(document: GenUiDocument): Boolean {
        if (!GenUiDocumentValidator.validate(document)) return false
        return runCatching {
            val projectDir = File(root, safePath(document.taskId))
            projectDir.mkdirs()
            val target = File(projectDir, "${safePath(document.documentId)}.json")
            val temp = File(projectDir, ".${target.name}.tmp")
            temp.writeText(document.toJson().toString(), Charsets.UTF_8)
            try {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                if (!temp.renameTo(target)) return false
            }
            true
        }.getOrDefault(false)
    }

    fun load(taskId: String, documentId: String): GenUiDocument? {
        if (taskId.isBlank() || documentId.isBlank()) return null
        val file = File(File(root, safePath(taskId)), "${safePath(documentId)}.json")
        return runCatching {
            val document = GenUiDocument.fromJson(JSONObject(file.readText(Charsets.UTF_8)))
            document.takeIf { it.taskId == taskId && it.documentId == documentId && GenUiDocumentValidator.validate(it) }
        }.getOrNull()
    }

    fun delete(taskId: String, documentId: String): Boolean {
        if (taskId.isBlank() || documentId.isBlank()) return false
        return File(File(root, safePath(taskId)), "${safePath(documentId)}.json").delete()
    }

    private fun safePath(value: String): String = value.trim().takeIf { it.matches(PATH_PATTERN) } ?: "invalid"

    private companion object { val PATH_PATTERN = Regex("[A-Za-z0-9_-]{1,80}") }
}

object GenUiDocumentValidator {
    fun validate(document: GenUiDocument): Boolean {
        if (document.validationStatus != GenUiValidationStatus.VALID) return false
        val compiled = document.compileForRender() as? GenerativeUiCompileResult.Accepted ?: return false
        val componentIds = collectComponentIds(compiled.value.document)
        if (document.actionDefinitions.any { it.elementId !in componentIds }) return false
        if (document.actionDefinitions.map { it.actionId }.distinct().size != document.actionDefinitions.size) return false
        return true
    }

    private fun collectComponentIds(document: GenerativeUiDocument): Set<String> = buildSet {
        document.blocks.forEach { block ->
            add(block.id)
            when (block) {
                is GenerativeUiBlock.Cards -> block.items.forEach { add(it.id) }
                is GenerativeUiBlock.Tabs -> block.items.forEach { add(it.id) }
                is GenerativeUiBlock.Timeline -> block.items.forEach { add(it.id) }
                is GenerativeUiBlock.Diagram -> block.nodes.forEach { add(it.id) }
                is GenerativeUiBlock.Route -> block.stops.forEach { add(it.id) }
                is GenerativeUiBlock.Checklist -> block.items.forEach { add(it.id) }
                is GenerativeUiBlock.Form -> { add(block.actionId); block.fields.forEach { add(it.id) } }
                is GenerativeUiBlock.Actions -> block.options.forEach { add(it.id) }
                is GenerativeUiBlock.Rating -> block.actionId?.let(::add)
                is GenerativeUiBlock.Approval -> listOf(block.approvalId, block.actionId, block.approveActionId, block.denyActionId, block.denyWithNoteActionId, block.alternativeActionId).forEach(::add)
                else -> Unit
            }
        }
    }
}
