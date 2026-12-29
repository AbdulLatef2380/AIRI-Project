package com.airi.assistant.ui.run

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.airi.assistant.core.ExecutionStatusBus
import com.airi.assistant.core.ExecutionTraceArchive
import com.airi.assistant.ui.activity.AgentActivityBus
import com.airi.assistant.ui.trace.InlineExecutionTrace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The chat's timeline on the run screen, so a run opens in AIRI's computer from here too. */
@Composable
internal fun RunComputerTrace(executionId: String, messageId: Long?, inProgress: Boolean) {
    val live by ExecutionStatusBus.trace.collectAsState()
    val activity by AgentActivityBus.recentEvents.collectAsState()
    val stored by produceState(ExecutionStatusBus.traceSnapshot(executionId), executionId, messageId) {
        if (value.isEmpty()) {
            value = withContext(Dispatchers.IO) {
                messageId?.let { ExecutionTraceArchive.getAll(listOf(it))[it] }.orEmpty()
            }
        }
    }
    InlineExecutionTrace(
        executionId = executionId,
        entries = if (live.firstOrNull()?.executionId == executionId) live else stored,
        isWorking = inProgress,
        activityEvents = activity,
    )
}
