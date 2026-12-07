package com.airi.assistant.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.CancellationException

/** The result of consuming a Prompt Builder request after the chat destination is composed. */
enum class PromptBuilderHandoffResult {
    NO_REQUEST,
    ACCEPTED,
    REJECTED,
}

/** Pure dispatch boundary so both Compose and JVM tests exercise the same Boolean contract. */
object PromptBuilderHandoffPolicy {
    fun dispatch(request: String?, sendMessage: (String) -> Boolean): PromptBuilderHandoffResult {
        val value = request?.takeIf { it.isNotBlank() } ?: return PromptBuilderHandoffResult.NO_REQUEST
        return try {
            if (sendMessage(value)) PromptBuilderHandoffResult.ACCEPTED else PromptBuilderHandoffResult.REJECTED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            PromptBuilderHandoffResult.REJECTED
        }
    }
}

/**
 * Navigation handoff effect. This composable must live inside the destination that should
 * receive the request. It consumes the saved request before dispatch and never retries a
 * rejected/throwing send automatically. A rejected request is returned to the caller so it
 * can be preserved as an editable composer draft for an explicit user retry.
 */
@Composable
fun PromptBuilderHandoffEffect(
    pendingRequest: String?,
    onConsumed: () -> Unit,
    sendMessage: (String) -> Boolean,
    onRejected: (String) -> Unit,
) {
    val currentOnConsumed by rememberUpdatedState(onConsumed)
    val currentSendMessage by rememberUpdatedState(sendMessage)
    val currentOnRejected by rememberUpdatedState(onRejected)

    LaunchedEffect(pendingRequest) {
        val request = pendingRequest?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        currentOnConsumed()
        if (PromptBuilderHandoffPolicy.dispatch(request, currentSendMessage) == PromptBuilderHandoffResult.REJECTED) {
            currentOnRejected(request)
        }
    }
}
