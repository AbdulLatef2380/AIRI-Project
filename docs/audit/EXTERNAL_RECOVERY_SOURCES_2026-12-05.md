# External recovery references — 2026-12-05

## Android connectivity

Source: https://developer.android.com/develop/connectivity/network-ops/reading-network-state

Relevant findings from the official Android documentation:

- `NET_CAPABILITY_INTERNET` alone is not proof of usable public internet.
- `NET_CAPABILITY_VALIDATED` is the closest system indication that the network currently provides public internet access, but it can still suffer sudden loss or filtering.
- Network capabilities and transports can change at any time.
- `registerDefaultNetworkCallback()` / `NetworkCallback` should be used to observe changes, and callbacks must be unregistered when no longer needed.
- `onLost()` means the network lost default-network status and may be disconnected; remaining networks must be checked.
- Captive portals may have INTERNET but not VALIDATED until the user signs in.

Application implication: AIRI should distinguish `NETWORK_UNAVAILABLE` from a transport/stream interruption and must not treat a validated network as a guarantee that a provider request will complete.

## OpenAI API error handling

Source: https://developers.openai.com/api/docs/guides/error-codes

Relevant findings from the official documentation:

- HTTP 429 can represent rate limiting, exhausted credit balance, or spend/usage limits; these are not the same recovery action.
- When `Retry-After` is present, application retry should wait at least that long; otherwise use bounded exponential backoff with jitter.
- HTTP 503 can represent temporary model overload and can be retried after a delay.
- Applications should distinguish connection errors, rate-limit errors, and API errors rather than exposing one generic failure.
- Persistent-error diagnostics should include model, provider error code, timestamp/timezone, and safe request context; secrets and sensitive payloads must not be logged.

Application implication: AIRI's normalized provider error taxonomy is directionally correct, but the UI classification must preserve exact safe codes and must not collapse quota/credit/spend-limit into a generic rate-limit or unavailable message.

## Local repository evidence at HEAD 98ed989278e501c043da9bdddde5447b6c900e53

- `ChatViewModel` has a `finally` safety net that emits a failed terminal trace if no terminal trace exists, calls `finishGeneration`, and clears `_isGenerating`.
- `AgentLoop` marks artifact tool failures terminal (`ArtifactToolFailurePolicy.shouldStopExecution`), but after the decision-cycle ceiling it still invokes a tool-free synthesis model call. A media tool failure can therefore create a second model failure before the user receives a final explanation.
- `CloudBackend` prevents retry/failover after any visible token to avoid duplication, preserving partial output but increasing the need for a typed mid-stream terminal cause.
- `CloudBackend.awaitNetworkOrReport` waits for connectivity and reports a generic no-internet message when the bounded wait expires.
- Local llama status handling explicitly separates native error, context overflow, cancellation, and normal completion, including stale callback guards.
- `ExecutionFailurePolicy.classify` currently has no explicit `NETWORK_UNAVAILABLE`, `NETWORK_INTERRUPTION`, `LOCAL_MODEL_STOPPED`, `PROCESS_INTERRUPTED`, or `TOOL_FAILED` enum kind; those causes may be mapped to provider unavailable, response failure, or agent-loop failure depending on message text.
- Durable task recovery intentionally pauses RUNNING tasks after process interruption and does not automatically replay arbitrary side effects, per `docs/adr/DURABLE_TASK_RECOVERY.md` and ADR-002.
