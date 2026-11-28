package com.airi.assistant.ui.viewmodel

import com.airi.assistant.execution.ExecutionRequest
import org.json.JSONArray

/**
 * Builds the prior-conversation turns sent to a model from stored messages.
 *
 * Two facts were invisible to the model before:
 *  - A user message whose attempt failed has no assistant reply. Several of them in a row looked
 *    like one fresh multi-part instruction ("you already asked me that before...").
 *  - Attachments are sent with the turn they belong to only. The stored `attachmentJson` was never
 *    read, so after a failed image analysis the model saw "analyze the image" with no image and
 *    answered "you did not attach any image".
 * Both are now stated explicitly in text. Attachment bytes are never re-sent here.
 */
internal object PriorConversationProjection {
    data class RawTurn(val role: String, val content: String, val attachmentJson: String? = null)

    const val UNANSWERED_PREFIX = "[Earlier message that was never answered because that attempt failed] "

    fun project(history: List<RawTurn>): List<ExecutionRequest.ConversationTurn> {
        val turns = history.filter { it.role.lowercase() in CHAT_ROLES }
        return turns.mapIndexed { index, turn ->
            val role = turn.role.lowercase()
            var content = turn.content
            if (role == "user") {
                val next = turns.getOrNull(index + 1)
                // History never contains the message being sent now, so a trailing user turn
                // (next == null) is just as unanswered as one followed by another user turn.
                if (next == null || next.role.equals("user", ignoreCase = true)) {
                    content = UNANSWERED_PREFIX + content
                }
                attachmentNote(turn.attachmentJson)?.let { note -> content = "$content\n$note" }
            }
            ExecutionRequest.ConversationTurn(role = role, content = content)
        }
    }

    internal fun attachmentNote(attachmentJson: String?): String? {
        if (attachmentJson.isNullOrBlank()) return null
        val entries = runCatching { JSONArray(attachmentJson) }.getOrNull() ?: return null
        val labels = buildList {
            for (index in 0 until entries.length()) {
                val entry = entries.optJSONObject(index) ?: continue
                val kind = entry.optString("kind", "file").lowercase().ifBlank { "file" }
                val mime = entry.optString("mime_type", "")
                add(if (mime.isBlank()) kind else "$kind ($mime)")
            }
        }
        if (labels.isEmpty()) return null
        return "[This message had an attachment: ${labels.joinToString(", ")}. " +
            "It is NOT included in this request; if its content is needed, ask the user to attach it again.]"
    }

    private val CHAT_ROLES = setOf("user", "assistant")
}
