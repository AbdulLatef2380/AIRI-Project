package com.airi.assistant.domain.auth

import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Deletes user-owned files which are not represented solely by Room or cacheDir.
 * Fixed child names and no-follow traversal keep cleanup inside app-private storage.
 */
internal class SensitiveLocalFileCleaner(private val filesDir: File) {
    fun clear(): Set<String> {
        val targets = setOf(
            "attachments",
            "profile",
            "agent_traces.json",
            "task_history.json",
            "execution_trace_archive.json",
            // GenUI documents are task-linked user data stored outside Room.
            "workspace/genui",
        )
        targets.forEach { name ->
            val child = File(filesDir, name)
            if (!deleteNoFollow(child)) throw IOException("Unable to remove private user data directory: $name")
        }
        // Backups and interrupted temp files of the trace stores hold copies of deleted data
        // (e.g. execution_trace_archive.json.bak, .agent_traces.json.<thread>.tmp, audit head markers).
        val swept = sweepDerivedFiles()
        return targets + swept
    }

    private fun sweepDerivedFiles(): Set<String> {
        val removed = mutableSetOf<String>()
        val children = filesDir.listFiles() ?: return removed
        children.forEach { child ->
            val name = child.name
            val derived = TRACE_FILE_BASES.any { base -> name == base || name.startsWith("$base.") || name.startsWith(".$base.") }
            if (derived) {
                if (!deleteNoFollow(child)) throw IOException("Unable to remove private trace file: $name")
                removed += name
            }
        }
        return removed
    }

    private companion object {
        val TRACE_FILE_BASES = listOf(
            "agent_traces.json",
            "task_history.json",
            "execution_trace_archive.json",
            "execution_audit_log.jsonl",
            "agent_file_history",
        )
    }

    private fun deleteNoFollow(file: File): Boolean {
        val path = file.toPath()
        if (!Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return true
        if (Files.isSymbolicLink(path)) return Files.deleteIfExists(path)
        if (file.isDirectory) {
            val children = file.listFiles() ?: throw IOException("Unable to enumerate private data directory")
            children.forEach { child ->
                if (!deleteNoFollow(child)) return false
            }
        }
        return !Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS) || Files.deleteIfExists(path)
    }
}
