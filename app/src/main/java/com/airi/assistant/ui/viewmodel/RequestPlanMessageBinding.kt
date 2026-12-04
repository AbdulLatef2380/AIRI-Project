package com.airi.assistant.ui.viewmodel

import com.airi.assistant.agent.request.RequestPlan

/**
 * Adds the planner's typed understanding to the in-memory projection of its exact user message.
 * This is presentation metadata only: it is not persisted and does not grant execution authority.
 */
internal fun bindRequestPlanUnderstanding(
    messages: List<ChatMessage>,
    userMessageId: Long,
    requestPlan: RequestPlan,
): List<ChatMessage> = messages.map { message ->
    if (message.id == userMessageId && message.isUser) {
        message.copy(taskUnderstanding = requestPlan.understanding)
    } else {
        message
    }
}
