# AIRI Response Stability Recovery Implementation Plan

> **For agentic workers:** Implement task-by-task on `main`, keeping each slice independently reviewable and testable.

**Goal:** Make every AIRI turn terminate exactly once with a truthful, user-safe reason across artifact tools, cloud/local streaming, cancellation, persistence, and Compose projection.

**Architecture:** Preserve the existing AgentLoop/HybridOrchestrator boundaries. Add typed terminal causes at the seams that currently collapse cancellation, tool failure, and transport failure into plain text; remove mandatory synthesis after terminal artifact failure; then project one identity-keyed turn model to Compose.

**Tech Stack:** Kotlin, Coroutines, Android Compose, JVM unit tests, Room/durable task trace.

**Spec:** `docs/audit/RESPONSE_STABILITY_AUDIT_2026-12-05.md`, `docs/adr/ADR-001-runtime-capability-execution-boundaries.md`, `docs/adr/ADR-002-durable-task-storage.md`, `docs/adr/DURABLE_TASK_RECOVERY.md`.

## Global Constraints

- Do not retry or replay non-idempotent side effects after visible output or process interruption.
- Do not change Gradle to bypass missing Android SDK.
- Every started generation must clear `_isGenerating` and emit one terminal trace.
- Partial text must never be classified as successful when the semantic terminal state is failure/cancel/timeout.
- Preserve provider/model identity and safe diagnostics; never log secrets.
- Keep changes on `main`; use atomic commits and verify before each commit/push.

## Review Focus

- Terminal artifact failure must not require another model request: AgentLoop regression test.
- A late/mismatched backend final callback must produce one terminal error: HybridOrchestrator regression test.
- Local cancellation after visible tokens must remain cancellation: backend/response-policy regression test.
- Explicit Stop must preserve useful partial text with a cancellation reason: ViewModel/policy regression test.
- Error notices must be ordered with their owning turn: Compose/presentation regression test where Android test support exists.

---

### Task 1: Artifact terminal failure boundary

**Files:**
- Modify: `app/src/main/java/com/airi/assistant/agent/loop/AgentLoop.kt:2199-2277`
- Test: `app/src/test/java/com/airi/assistant/agent/loop/AgentLoopVerticalIntegrationTest.kt` or a focused AgentLoop test

**Interfaces:**
- Consumes `ArtifactToolFailurePolicy.shouldStopExecution` and `ToolResult.Error.code/message`.
- Produces `LoopResult(TerminalState.FAILURE, failureMessage=...)` without calling synthesis.

- [ ] Add a scripted orchestrator/tool fixture where the artifact tool returns `IMAGE_GENERATION_FAILED` and the next model call would fail if invoked.
- [ ] Run the focused test and capture the pre-fix failure showing an unexpected second model call.
- [ ] Return the terminal failure immediately after publishing one terminal status; preserve safe failure code/message in `failureMessage`.
- [ ] Run the focused test and the existing AgentLoop vertical suite.
- [ ] Commit `fix: close artifact failures without mandatory synthesis`.

### Task 2: Exactly-one terminal callback and final mismatch

**Files:**
- Modify: `app/src/main/java/com/airi/assistant/execution/HybridOrchestrator.kt:289-385`
- Modify if needed: `app/src/main/java/com/airi/assistant/execution/backend/RuntimeBackend.kt`
- Test: focused HybridOrchestrator/backend contract test

**Interfaces:**
- Consumes backend token/complete/error callbacks.
- Produces one guarded terminal delivery and records late/mismatch callbacks as dropped diagnostics.

- [ ] Add a fake backend that emits a prefix and a non-prefix final result; assert one error and no fallback after visible output.
- [ ] Add a fake backend that emits error then late completion; assert exactly one user terminal callback.
- [ ] Implement an atomic per-attempt terminal gate for complete/error/mismatch/cancel paths.
- [ ] Run focused tests and existing orchestrator tests.
- [ ] Commit `fix: enforce runtime backend terminal delivery`.

### Task 3: Typed local cancellation and partial persistence

**Files:**
- Modify: `app/src/main/java/com/airi/assistant/execution/backend/LocalLlamaBackend.kt`
- Modify: `app/src/main/java/com/airi/assistant/ai/LlamaManager.kt` only if callback metadata must be extended
- Modify: `app/src/main/java/com/airi/assistant/ui/viewmodel/GenerationResponsePolicy.kt`
- Modify: `app/src/main/java/com/airi/assistant/ui/viewmodel/ChatViewModel.kt`
- Test: local backend/response-policy/ViewModel seam tests

**Interfaces:**
- Consumes native cancellation and partial text.
- Produces explicit `CANCELLED` outcome, optional saved partial, and no `COMPLETED` trace.

- [ ] Add a test that cancellation after a token is not classified as success.
- [ ] Change explicit Stop policy to save non-empty partial output with cancellation metadata, without marking success.
- [ ] Ensure cancellation cleanup remains `NonCancellable` where persistence is required.
- [ ] Run focused tests.
- [ ] Commit `fix: preserve truthful local cancellation outcomes`.

### Task 4: Normalized failure taxonomy

**Files:**
- Modify: `app/src/main/java/com/airi/assistant/ui/viewmodel/ExecutionFailurePolicy.kt`
- Modify: `app/src/main/java/com/airi/assistant/ui/viewmodel/ChatViewModel.kt`
- Test: policy matrix tests

**Interfaces:**
- Consumes normalized provider/tool/network/native causes.
- Produces distinct UI stage/kind/message action while retaining safe detail.

- [ ] Add table-driven tests for network unavailable/interrupted, tool failure, local model error/cancel, provider quota/rate/credentials/503, timeout, and process interruption.
- [ ] Add explicit kinds only where existing normalized sources can supply them without string guessing.
- [ ] Map each new kind to existing/new localized resources and recovery action.
- [ ] Run policy tests and resource compile if available.
- [ ] Commit `fix: preserve actionable execution failure causes`.

### Task 5: Identity-keyed turn presentation

**Files:**
- Modify: `app/src/main/java/com/airi/assistant/ui/screens/ChatScreen.kt`
- Add/modify presentation model near existing chat presentation policy
- Test: Compose/presentation test where tooling exists

**Interfaces:**
- Consumes `messages`, `streamingText`, `ExecutionErrorProjection`, stop notice, trace IDs.
- Produces one ordered presentation unit per execution/turn, with error/partial immediately after its owning response.

- [ ] Add a deterministic presentation ordering test with two user turns and a failure on the second.
- [ ] Replace global independent error/stop items with execution/message-keyed items while preserving reverse-layout behavior.
- [ ] Keep accessibility semantics and stable keys.
- [ ] Run JVM/Compose tests available in the environment.
- [ ] Commit `fix: anchor terminal notices to their owning chat turn`.

### Task 6: Recovery and lifecycle proof

**Files:**
- Modify only if tests expose a seam in `ConversationExecutionCoordinator.kt`, durable recovery, or `ChatViewModel.kt`
- Add focused tests and audit updates

- [ ] Stress concurrent send/stop/send and assert queued requests are cleared or intentionally dispatched once.
- [ ] Add process interruption projection test: paused durable task appears as recoverable, with no automatic side-effect replay.
- [ ] Add watchdog/network stall test with virtual time where feasible.
- [ ] Update audit with PASS/FAIL/NOT RUN evidence.
- [ ] Commit `test: cover generation recovery and lifecycle races`.

### Task 7: Full verification and delivery

- [ ] Run `git diff --check`.
- [ ] Review staged diff for secrets and generated files.
- [ ] Run `./gradlew :app:testDebugUnitTest --no-daemon`.
- [ ] Run `./gradlew :app:lintDebug --no-daemon`.
- [ ] Run `./gradlew :app:assembleRelease --no-daemon`.
- [ ] Run `./gradlew :app:connectedDebugAndroidTest --no-daemon`.
- [ ] Record each gate as PASS/FAIL/NOT RUN with exact cause.
- [ ] Push atomic commits to `origin/main` only after verification.
- [ ] Verify local/remote HEAD equality and clean working tree.
