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
 * receive the request. It consumes the handoff after an accepted send or after handing a
 * rejected request to the destination's editable draft. It never replays a rejected/throwing
 * send automatically when navigation removes and recreates this effect.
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
        when (PromptBuilderHandoffPolicy.dispatch(request, currentSendMessage)) {
            PromptBuilderHandoffResult.ACCEPTED -> currentOnConsumed()
            PromptBuilderHandoffResult.REJECTED -> {
                currentOnRejected(request)
                currentOnConsumed()
            }
            PromptBuilderHandoffResult.NO_REQUEST -> Unit
        }
    }
}
