package com.airi.assistant.ui.generative

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** File-backed persistence for validated GenUI envelopes, isolated per project. */
class GenUiDocumentStore(private val root: File) {
    fun save(document: GenUiDocument): Boolean {
        if (!GenUiDocumentValidator.validate(document)) return false
        return runCatching {
            prune()
            val payload = document.toJson().toString()
            if (payload.toByteArray(Charsets.UTF_8).size > MAX_DOCUMENT_BYTES) return false
            val envelope = JSONObject()
                .put("document", JSONObject(payload))
                .put("sha256", sha256(payload))
            val projectDir = File(root, safePath(document.taskId))
            projectDir.mkdirs()
            val target = File(projectDir, "${safePath(document.documentId)}.json")
            val temp = File(projectDir, ".${target.name}.tmp")
            temp.writeText(envelope.toString(), Charsets.UTF_8)
            try {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                if (!temp.renameTo(target)) return false
            }
            prune()
            true
        }.getOrDefault(false)
    }

    fun load(taskId: String, documentId: String): GenUiDocument? {
        if (taskId.isBlank() || documentId.isBlank()) return null
        val file = File(File(root, safePath(taskId)), "${safePath(documentId)}.json")
        return runCatching {
            val envelope = JSONObject(file.readText(Charsets.UTF_8))
            val payload = envelope.optJSONObject("document") ?: return@runCatching null
            val serialized = payload.toString()
            val expectedHash = envelope.optString("sha256")
            if (expectedHash.isBlank() || !MessageDigest.isEqual(
                    expectedHash.lowercase().toByteArray(Charsets.US_ASCII),
                    sha256(serialized).toByteArray(Charsets.US_ASCII),
                )
            ) return@runCatching null
            val document = GenUiDocument.fromJson(payload)
            document.takeIf { it.taskId == taskId && it.documentId == documentId && GenUiDocumentValidator.validate(it) }
        }.getOrNull()
    }

    fun delete(taskId: String, documentId: String): Boolean {
        if (taskId.isBlank() || documentId.isBlank()) return false
        return File(File(root, safePath(taskId)), "${safePath(documentId)}.json").delete()
    }

    /** Bounds derived UI state; it never touches user-owned artifact files. */
    fun prune(nowMs: Long = System.currentTimeMillis()): Int {
        if (!root.exists()) return 0
        var removed = 0
        root.walkTopDown().filter { it.isFile && (it.name.endsWith(".tmp") || it.name.endsWith(".part")) }
            .filter { it.lastModified() in 1L..(nowMs - TEMP_MAX_AGE_MS) }
            .forEach { if (it.delete()) removed++ }

        val cutoff = nowMs - MAX_DOCUMENT_AGE_MS
        val documents = root.walkTopDown().filter { it.isFile && it.extension == "json" }
            .sortedByDescending { it.lastModified() }.toList()
        documents.filter { it.lastModified() in 1L until cutoff }
            .forEach { if (it.delete()) removed++ }

        val remaining = documents.filter { it.exists() && it.lastModified() >= cutoff }
        var total = remaining.sumOf { it.length() }
        remaining.asReversed().forEach { file ->
            val size = file.length()
            if (total > MAX_TOTAL_BYTES && file.delete()) {
                total -= size
                removed++
            }
        }
        remaining.groupBy { it.parentFile }.values.forEach { taskFiles ->
            taskFiles.sortedByDescending { it.lastModified() }
                .drop(MAX_DOCUMENTS_PER_TASK)
                .forEach { if (it.delete()) removed++ }
        }
        return removed
    }

    private fun safePath(value: String): String = value.trim().takeIf { it.matches(PATH_PATTERN) } ?: "invalid"

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private companion object {
        val PATH_PATTERN = Regex("[A-Za-z0-9_-]{1,80}")
        const val MAX_DOCUMENT_BYTES = 512 * 1024L
        const val MAX_TOTAL_BYTES = 16L * 1024L * 1024L
        const val MAX_DOCUMENTS_PER_TASK = 20
        const val MAX_DOCUMENT_AGE_MS = 30L * 24L * 60L * 60L * 1000L
        const val TEMP_MAX_AGE_MS = 60L * 60L * 1000L
    }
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
