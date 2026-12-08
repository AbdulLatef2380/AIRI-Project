package com.airi.assistant.core

import com.airi.assistant.agent.planning.GoalNode

/** Immutable evidence emitted for one completed typed plan node. */
data class NodeExecutionRecord(
    val node: GoalNode,
    val success: Boolean,
    val message: String? = null,
)
