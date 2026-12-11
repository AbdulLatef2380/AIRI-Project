package com.airi.assistant.agent.durable

import com.airi.assistant.core.AgentEvent
import com.airi.assistant.data.run.AgentRunStore

/** Derived read-model projector; it never writes to the canonical journal. */
class TaskEventProjector {
    suspend fun project(event: AgentEvent) {
        AgentRunStore.recordLiveEvent(event)
    }
}
