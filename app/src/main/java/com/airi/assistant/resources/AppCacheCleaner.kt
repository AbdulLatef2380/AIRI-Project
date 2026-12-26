package com.airi.assistant.resources

import java.io.File

/**
 * Clears regenerable files from the app cache directories.
 *
 * Kept on purpose: chat attachments (conversations still point at them), the
 * active vision projector, in-progress project imports, and AIRI temp files
 * young enough to still be in use.
 */
object AppCacheCleaner {
    private val protectedNames = setOf("chat_attachments", "mmproj_active.gguf", "project-file-imports")
    private const val IN_USE_WINDOW_MS = 10L * 60L * 1000L

    fun removableFiles(roots: List<File>, nowMs: Long = System.currentTimeMillis()): List<File> =
        roots.flatMap { root ->
            root.listFiles().orEmpty()
                .filter { it.name !in protectedNames }
                .flatMap { entry -> entry.walkTopDown().filter(File::isFile).toList() }
                .filterNot { it.name.startsWith("airi_") && nowMs - it.lastModified() < IN_USE_WINDOW_MS }
        }

    fun size(roots: List<File>, nowMs: Long = System.currentTimeMillis()): Long =
        removableFiles(roots, nowMs).sumOf { it.length() }

    /** Returns the number of bytes actually freed. */
    fun clear(roots: List<File>, nowMs: Long = System.currentTimeMillis()): Long = removableFiles(roots, nowMs).sumOf { file ->
        val length = file.length()
        if (file.delete()) length else 0L
    }
}
