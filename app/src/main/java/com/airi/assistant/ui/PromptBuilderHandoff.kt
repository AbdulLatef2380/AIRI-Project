package com.airi.assistant.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.CancellationException
import java.util.LinkedHashMap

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
 * Bounded process memory for rejected navigation handoffs. The effect is owned
 * by a navigation destination, so its remember state disappears when that
 * destination is removed. This marker prevents a rejected request from being
 * dispatched again while keeping the request available to the composer for an
 * explicit user retry.
 */
private object RejectedHandoffLedger {
    private const val MAX_ENTRIES = 64
    private val rejected = object : LinkedHashMap<String, Unit>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean =
            size > MAX_ENTRIES
    }

    @Synchronized
    fun contains(request: String): Boolean = request in rejected

    @Synchronized
    fun remember(request: String) {
        rejected[request] = Unit
    }
}

/**
 * Navigation handoff effect. This composable must live inside the destination that should
 * receive the request. It consumes the saved request only after dispatch is accepted and
 * never retries a rejected/throwing send automatically. A rejected request remains available
 * to the caller so it can be preserved as an editable composer draft for an explicit retry.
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
    var rejectedRequest by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(pendingRequest) {
        val request = pendingRequest?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (request == rejectedRequest || RejectedHandoffLedger.contains(request)) return@LaunchedEffect
        when (PromptBuilderHandoffPolicy.dispatch(request, currentSendMessage)) {
            PromptBuilderHandoffResult.ACCEPTED -> currentOnConsumed()
            PromptBuilderHandoffResult.REJECTED -> {
                rejectedRequest = request
                RejectedHandoffLedger.remember(request)
                currentOnRejected(request)
            }
            PromptBuilderHandoffResult.NO_REQUEST -> Unit
        }
    }
}
