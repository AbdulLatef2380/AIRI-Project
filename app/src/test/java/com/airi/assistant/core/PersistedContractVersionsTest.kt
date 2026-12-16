package com.airi.assistant.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source-level guards for phase 1 §1.5 and for the identity propagation fix. They fail when the registry
 * drifts from the declarations it mirrors, when a governing store gains a destructive migration, and
 * when the chat path stops forwarding the task identity.
 */
class PersistedContractVersionsTest {
    private val root = repoRoot()
    private val main = File(root, "app/src/main/java/com/airi/assistant")

    private fun text(relative: String): String = File(main, relative).also { assertTrue("$relative missing", it.isFile) }.readText()

    private fun intAfter(source: String, regex: Regex): Int =
        (regex.find(source) ?: error("pattern $regex not found")).groupValues[1].toInt()

    @Test
    fun registryMatchesTheDeclarationsItMirrors() {
        fun v(name: String) = PersistedContractVersions.byName(name)!!.currentVersion
        assertEquals(v(PersistedContractVersions.AIRI_DATABASE), intAfter(text("memory/AiriDatabase.kt"), Regex("""version\s*=\s*(\d+),""")))
        assertEquals(v(PersistedContractVersions.AGENT_RUN_PROJECTION_DB), intAfter(text("data/run/AgentRunEntities.kt"), Regex("""const val VERSION\s*=\s*(\d+)""")))
        assertEquals(v("DurableTaskFileDocument"), intAfter(text("agent/durable/DurableTaskJsonCodec.kt"), Regex("""const val CURRENT_SCHEMA_VERSION\s*=\s*(\d+)""")))
        assertEquals(v("DurableTask.checkpoint"), intAfter(text("agent/durable/DurableTask.kt"), Regex("""const val CURRENT_CHECKPOINT_SCHEMA_VERSION\s*=\s*(\d+)""")))
        assertEquals(v("TaskContinuitySnapshot"), intAfter(text("agent/durable/TaskContinuitySnapshot.kt"), Regex("""const val SCHEMA_VERSION\s*=\s*(\d+)""")))
        assertEquals(v("AgentTrace"), intAfter(text("ai/agent/trace/AgentTrace.kt"), Regex("""const val CURRENT_SCHEMA_VERSION\s*=\s*(\d+)""")))
        assertEquals(v("CanonicalTaskEvent"), CanonicalTaskEvent.CURRENT_SCHEMA_VERSION)
        assertEquals(v("ExecutionTraceArchive.event"), PersistedContractVersions.ARCHIVE_EVENT_SCHEMA_VERSION)
    }

    @Test
    fun everyContractCanReadItsOwnCurrentVersion() {
        val names = PersistedContractVersions.ALL.map { it.name }
        assertEquals(names.size, names.toSet().size)
        PersistedContractVersions.ALL.forEach {
            assertTrue(it.name, it.oldestReadableVersion in 0..it.currentVersion)
            assertTrue("${it.name} needs a note", it.note.isNotBlank())
        }
    }

    @Test
    fun onlyTheDerivedRunProjectionMayFallBackToDestructiveMigration() {
        val offenders = main.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.readText().contains(".fallbackToDestructiveMigration") }
            .map { it.relativeTo(main).invariantSeparatorsPath }
            .toList()
        assertEquals(listOf("data/run/AgentRunStore.kt"), offenders)
        assertFalse(PersistedContractVersions.byName(PersistedContractVersions.AGENT_RUN_PROJECTION_DB)!!.governing)
    }

    @Test
    fun migrationsNeverDropGoverningTaskTablesOrColumns() {
        val sql = text("memory/AiriDatabase.kt") + text("agent/durable/DurableTaskRoomStore.kt")
        val destructive = Regex("""(?i)DROP\s+(TABLE|COLUMN)\s+(IF\s+EXISTS\s+)?["`]?(durable_|agent_run)""")
        assertFalse("a migration drops a governing table/column", destructive.containsMatchIn(sql))
        assertFalse(Regex("""(?i)ALTER\s+TABLE\s+durable_\w+\s+DROP\s+COLUMN""").containsMatchIn(sql))
    }

    @Test
    fun chatPathForwardsTheDurableTaskIdentityToTheTraceBusBehindTheFlag() {
        val loop = text("agent/loop/AgentLoop.kt")
        val calls = Regex("""ExecutionStatusBus\.onGraphStarted\((.*?)\n\s*\)""", RegexOption.DOT_MATCHES_ALL).findAll(loop).toList()
        assertEquals("AgentLoop must keep exactly three onGraphStarted call sites", 3, calls.size)
        calls.forEach {
            assertTrue(it.value.contains("taskId = durableTaskId"))
            assertTrue(it.value.contains("runId = durableTaskId?.let { durableTaskRunId }"))
        }
        val chat = text("ui/viewmodel/ChatViewModel.kt")
        assertTrue(chat.contains("durableTaskId = activeDurableTaskId"))
        assertTrue(chat.contains("AgentFeatureFlag.CANONICAL_EXECUTION_IDENTITY"))
        assertTrue(text("app/AIRIApplication.kt").contains("AgentFeatureFlags.attach("))
    }

    @Test
    fun archiveEventsCarryAnAdditiveSchemaVersionAndReadLegacyRecords() {
        val archive = text("core/ExecutionTraceArchive.kt")
        assertTrue(archive.contains("""put("schemaVersion", PersistedContractVersions.ARCHIVE_EVENT_SCHEMA_VERSION)"""))
        assertTrue(archive.contains("""json.optInt("schemaVersion", PersistedContractVersions.ARCHIVE_EVENT_LEGACY_SCHEMA_VERSION)"""))
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            if (dir != null && File(dir!!, "app").isDirectory && File(dir!!, "gradlew").isFile) return dir!!
            dir = dir?.parentFile
        }
        error("Repository root with app/ and gradlew not found from ${System.getProperty("user.dir")}")
    }
}
