package com.airi.assistant.memory

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.airi.assistant.memory.entity.ChatMessage
import com.airi.assistant.memory.entity.ChatMessagePartsCodec
import com.airi.assistant.memory.entity.GenUiMessagePart
import com.airi.assistant.memory.entity.FinalMessagePart
import com.airi.assistant.memory.repository.MemoryManager
import com.airi.assistant.ui.generative.GenerativeUiCompiler
import com.airi.assistant.ui.generative.GenerativeUiMessageProjectionPolicy
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryDaoInsertIdTest {

    private lateinit var database: AiriDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AiriDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun editingLongTermMemoryChangesContentAndPreservesScopedMetadata() = runBlocking {
        val dao = database.memoryDao()
        val memoryId = dao.insertMessage(
            ChatMessage(
                sessionId = "memory-edit-session",
                role = "assistant",
                content = "Original approved memory",
                isMemory = true,
                projectId = "project-memory-edit",
                memorySource = "USER_EXPLICIT",
                provenance = "User approved correction",
                confidence = 0.8f,
                importance = 73,
                memoryScope = "PROJECT",
                privacyLevel = 2,
                expiresAtMs = 9_999L
            )
        )
        val updated = dao.updateLongTermMemory(
            memoryId = memoryId,
            content = "Edited approved memory",
            provenance = "User approved correction",
            confidence = 1f,
            importance = 73,
            projectId = "project-memory-edit",
            memoryScope = "PROJECT",
            privacyLevel = 2,
            expiresAtMs = 9_999L,
            updatedAtMs = 10_000L
        )
        val stored = dao.getMessageById(memoryId)!!

        assertEquals(1, updated)
        assertEquals("Edited approved memory", stored.content)
        assertEquals("project-memory-edit", stored.projectId)
        assertEquals("PROJECT", stored.memoryScope)
        assertEquals(2, stored.privacyLevel)
        assertEquals(73, stored.importance)
        assertEquals(9_999L, stored.expiresAtMs)
        assertEquals("User approved correction", stored.provenance)

        val chatId = dao.insertMessage(ChatMessage(sessionId = "memory-edit-session", role = "user", content = "Normal chat"))
        assertEquals(
            0,
            dao.updateLongTermMemory(
                memoryId = chatId,
                content = "Must not change",
                provenance = "unused",
                confidence = 1f,
                importance = 1,
                projectId = "",
                memoryScope = "SESSION",
                privacyLevel = 1,
                expiresAtMs = -1L,
                updatedAtMs = 10_000L
            )
        )
        assertEquals("Normal chat", dao.getMessageById(chatId)!!.content)
    }

    @Test
    fun insertMessageReturnsThePersistedRowId() = runBlocking {
        val dao = database.memoryDao()
        val firstId = dao.insertMessage(
            ChatMessage(sessionId = "insert-id-test", role = "user", content = "First message")
        )
        val secondId = dao.insertMessage(
            ChatMessage(sessionId = "insert-id-test", role = "assistant", content = "Second message")
        )

        val storedIds = dao.getSessionMessages("insert-id-test").map { it.id }.toSet()

        assertTrue(firstId > 0L)
        assertTrue(secondId > firstId)
        assertEquals(setOf(firstId, secondId), storedIds)
    }

    @Test
    fun chatMessagePartsCanBeBoundToTheGeneratedMessageId() = runBlocking {
        val dao = database.memoryDao()
        val messageId = dao.insertMessage(
            ChatMessage(sessionId = "parts-id-test", role = "assistant", content = "answer")
        )
        val partsJson = """{"schemaVersion":1,"parts":[{"id":"genui","order":0,"type":"genui","schemaVersion":1,"sourceMessageId":"$messageId","sourceTaskId":"task-1","sourceRunId":"run-1"},{"id":"final","order":1,"type":"final","text":"answer","verified":false}]}"""

        val updated = dao.updateChatMessageParts(messageId, partsJson)

        assertEquals(1, updated)
        assertEquals(partsJson, dao.getMessageById(messageId)?.partsJson)
        val restored = ChatMessagePartsCodec.decode(dao.getMessageById(messageId)!!.partsJson!!)
        val genUiPart = restored.filterIsInstance<GenUiMessagePart>().single()
        assertEquals(messageId.toString(), genUiPart.sourceMessageId)
        assertEquals(0, dao.updateChatMessageParts(Long.MAX_VALUE, partsJson))
    }

    @Test
    fun memoryManagerAtomicallyPersistsAndRestoresMessagePartsWithVerifiedGenUiIdentity() = runBlocking {
        val sessionId = "memory-manager-genui-e2e"
        val taskId = "task-e2e"
        val runId = "run-e2e"
        val source = """```airi-ui
{"version":1,"blocks":[{"type":"stat","id":"result","value":"42"}]}
```"""
        val compiled = requireNotNull(GenerativeUiCompiler.compile(source))
        val manager = MemoryManager(
            context = ApplicationProvider.getApplicationContext(),
            databaseOverride = database,
        )

        val stored = manager.recordChatMessage(
            sessionId = sessionId,
            role = "assistant",
            content = "answer",
            taskId = taskId,
            taskRunId = runId,
            partsJsonForMessageId = { messageId ->
                ChatMessagePartsCodec.encode(
                    listOf(
                        GenUiMessagePart(
                            id = "genui",
                            order = 0,
                            schemaVersion = compiled.document.version,
                            sourceMessageId = messageId.toString(),
                            sourceTaskId = taskId,
                            sourceRunId = runId,
                        ),
                        FinalMessagePart(id = "final", order = 1, text = "answer"),
                    ),
                )
            },
        )

        val restored = manager.getRecentMessages(sessionId, limit = 10).single()
        val parts = ChatMessagePartsCodec.decode(restored.partsJson!!)
        val marker = parts.filterIsInstance<GenUiMessagePart>().single()

        assertTrue(stored.id > 0L)
        assertEquals(stored.id, restored.id)
        assertEquals(taskId, restored.taskId)
        assertEquals(runId, restored.taskRunId)
        assertEquals(stored.id.toString(), marker.sourceMessageId)
        assertEquals(taskId, marker.sourceTaskId)
        assertEquals(runId, marker.sourceRunId)
        assertTrue(
            GenerativeUiMessageProjectionPolicy.mayPresent(
                parts = parts,
                compiled = compiled,
                messageId = restored.id.toString(),
                taskId = taskId,
                runId = runId,
            ),
        )
        assertFalse(
            GenerativeUiMessageProjectionPolicy.mayPresent(
                parts = parts,
                compiled = compiled,
                messageId = "stale-message-id",
                taskId = taskId,
                runId = runId,
            ),
        )
    }

    @Test
    fun memoryListAndClearNeverExposeOrDeleteChatHistory() = runBlocking {
        val dao = database.memoryDao()
        val userMessageId = dao.insertMessage(
            ChatMessage(sessionId = "safe-clear-session", role = "user", content = "private chat", isMemory = false)
        )
        val assistantMessageId = dao.insertMessage(
            ChatMessage(sessionId = "safe-clear-session", role = "assistant", content = "chat reply", isMemory = false)
        )
        val savedMemoryId = dao.insertMessage(
            ChatMessage(sessionId = "safe-clear-session", role = "user", content = "saved preference", isMemory = true)
        )

        assertEquals(listOf(savedMemoryId), dao.getRecentMemories(100).map { it.id })
        assertEquals(setOf(userMessageId, assistantMessageId), dao.getRecentChatMessages(100).map { it.id }.toSet())
        assertEquals(1, dao.getMemoryCount())
        assertEquals(2, dao.getMessageCount())
        assertEquals(listOf(savedMemoryId), dao.getAllLongTermMemoryIds())
        assertEquals(0, dao.deleteLongTermMemory(userMessageId))

        dao.clearSemanticMemories()

        assertEquals(
            setOf("private chat", "chat reply"),
            dao.getMessagesForSession("safe-clear-session").map { it.content }.toSet()
        )
        assertEquals(0, dao.getMemoryCount())
        assertEquals(2, dao.getMessageCount())
        assertEquals(null, dao.getMessageById(savedMemoryId))
    }
}
