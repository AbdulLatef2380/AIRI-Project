package com.airi.assistant.domain.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SensitiveLocalFileCleanerTest {
    @Test
    fun clearsAttachmentAndProfilePayloadsButLeavesUnrelatedAppData() {
        val root = Files.createTempDirectory("airi-private-files-test").toFile()
        try {
            File(root, "attachments/message.txt").apply { parentFile!!.mkdirs(); writeText("private attachment") }
            File(root, "profile/account/avatar.jpg").apply { parentFile!!.mkdirs(); writeText("private profile photo") }
            File(root, "agent_traces.json").writeText("private trace")
            File(root, "execution_trace_archive.json").writeText("private archive")
            File(root, "workspace/genui/task-1/document.json").apply { parentFile!!.mkdirs(); writeText("private genui") }
            val retainedModel = File(root, "models/local.gguf").apply { parentFile!!.mkdirs(); writeText("model") }

            SensitiveLocalFileCleaner(root).clear()

            assertFalse(File(root, "attachments").exists())
            assertFalse(File(root, "profile").exists())
            assertFalse(File(root, "agent_traces.json").exists())
            assertFalse(File(root, "execution_trace_archive.json").exists())
            assertFalse(File(root, "workspace/genui").exists())
            assertTrue(retainedModel.isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun clearsTraceBackupsTempFilesAndAuditStreamButNotUnrelatedLookalikes() {
        val root = Files.createTempDirectory("airi-private-derived-test").toFile()
        try {
            val derived = listOf(
                "execution_trace_archive.json.bak",
                "execution_trace_archive.json.tmp",
                ".agent_traces.json.42.tmp",
                "execution_audit_log.jsonl",
                "execution_audit_log.jsonl.head",
                "execution_audit_log.jsonl.head.tmp",
            ).map { File(root, it).apply { writeText("derived copy of deleted data") } }
            File(root, "agent_file_history/abc/001.meta").apply { parentFile!!.mkdirs(); writeText("snapshot") }
            val unrelated = File(root, "agent_traces_notes.txt").apply { writeText("keep") }

            SensitiveLocalFileCleaner(root).clear()

            derived.forEach { assertFalse("${it.name} must be removed", it.exists()) }
            assertFalse(File(root, "agent_file_history").exists())
            assertTrue(unrelated.isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun removesSymlinkWithoutDeletingItsExternalTarget() {
        val root = Files.createTempDirectory("airi-private-link-test").toFile()
        val outside = Files.createTempDirectory("airi-outside-private-test").toFile()
        try {
            val targetFile = File(outside, "keep.txt").apply { writeText("outside") }
            val attachments = File(root, "attachments").apply { mkdirs() }
            val link = File(attachments, "external")
            Files.createSymbolicLink(link.toPath(), outside.toPath())

            SensitiveLocalFileCleaner(root).clear()

            assertFalse(link.exists() || Files.isSymbolicLink(link.toPath()))
            assertTrue(targetFile.isFile)
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }
}
