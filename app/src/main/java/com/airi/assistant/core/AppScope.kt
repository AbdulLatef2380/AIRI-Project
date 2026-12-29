package com.airi.assistant.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Process-lifetime coroutine scope for work that must outlive any single
 * ViewModel/Activity instance — most importantly, an in-flight local or
 * cloud LLM generation.
 *
 * Root cause this addresses: the chat generation coroutine used to be
 * launched on `viewModelScope`. `viewModelScope` is cancelled the moment
 * `ChatViewModel.onCleared()` runs (e.g. the hosting Activity finishes,
 * such as when the user swipes AIRI from Recents or the system recreates
 * the Activity under memory pressure). That cancellation silently killed
 * an in-progress response with no error surfaced to the user — the "app
 * stops replying when you leave it or lock the screen" symptom.
 *
 * [scope] is tied to [SupervisorJob] + [Dispatchers.Default] and is never
 * cancelled by UI lifecycle events. It only goes away with the process
 * itself. Pair it with [com.airi.assistant.ai.service.AIGenerationService]
 * (a foreground service) so the OS also doesn't kill the *process* while a
 * generation this scope owns is running.
 *
 * Known limitation (documented rather than silently glossed over): moving
 * the job here keeps the generation *running* across a ViewModel
 * recreation, but `ChatViewModel`'s own StateFlows (`isGenerating`,
 * `streamingText`, …) are still instance state. A freshly recreated
 * ChatViewModel will not retroactively show progress from a job started by
 * a previous instance — it will pick up the finished/streamed message once
 * persisted to Room. Fully reattaching live progress across a ViewModel
 * swap would additionally require moving that state into an
 * application-scoped repository, which is a larger change than this fix.
 */
object AppScope {
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
