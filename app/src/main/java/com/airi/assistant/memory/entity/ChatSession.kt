package com.airi.assistant.memory.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.airi.assistant.domain.ConversationTitleSource

@Entity(tableName = "chat_sessions")
data class ChatSession(
    @PrimaryKey val id: String,
    val title: String,
    /** Ownership of the title; persisted so automatic work can never overwrite a manual title. */
    val titleSource: String = ConversationTitleSource.DEFAULT.name,
    val isPinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
