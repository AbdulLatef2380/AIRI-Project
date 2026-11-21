package com.airi.assistant.execution.cloud

import com.airi.assistant.execution.ExecutionRequest

/**
 * Retry gate for a model stream. A retry is only safe before any visible
 * output and when the turn is not forcing a tool action. Forced/native tool
 * turns are conservative: losing the response must not cause the same action
 * to be requested twice by transport recovery.
 */
object CloudRetrySafety {
    fun retryableBeforeDispatch(
        request: ExecutionRequest,
        emittedAnyToken: Boolean,
    ): Boolean = !emittedAnyToken && request.toolChoice == ExecutionRequest.ToolChoice.AUTO
}
