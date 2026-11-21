# P0-D: Implementation and Verification Summary

This change addresses **D1, D2, and D3 only**. It does not claim unlimited execution or Android device-matrix verification.

## D1 — Durable task work

- WorkManager unique work is now keyed by `(taskId, scheduledRunId)`; the small worker input carries both task and run identity plus the optional step ID. WorkManager's own retry attempt receives a distinct persisted run ID while staying in the same unique-work chain.
- Task tags allow cancellation of every scheduled run owned by one task. Cancellation is committed to Room before WorkManager cancellation is requested, preventing a racing worker from claiming a new run after the terminal state is stored.
- Network and charging constraints are projected from the persisted task through a platform-neutral policy with a JVM contract test. The worker continues to claim only persisted `QUEUED` work, and new manager instances load tasks from Room; interrupted `RUNNING` tasks remain paused rather than being blindly replayed.
- Existing Android instrumentation tests cover manager recreation/Room recovery and task persistence. The new per-run identity and constraint projection tests were added but could not be run in this environment.

## D2 — Android services, model downloads, and platform behavior

- Model transfer is consolidated on `ModelDownloadWorker`; the old service is an inert compatibility tombstone and is removed from the app manifest. The worker uses the same app-private model directory/fallback as the manager, WorkManager constraints, resumable partial files, integrity checks, and persisted WorkInfo state.
- The worker promotes to a foreground worker with a low-importance ongoing download notification and `dataSync` type on API 29+; the WorkManager `SystemForegroundService` manifest declaration and the existing foreground-service permissions are explicit. Cancellation is cooperative and retains partial bytes for a later enqueue.
- ViewModel startup queries WorkManager for catalog downloads so active work/progress can be shown again after screen or process recreation. The catalog UI now reads persisted progress and cancels by filename.
- Static review by API 26/31/34/35/36 is in [`P0-D2-model-download-android-api-review.md`](P0-D2-model-download-android-api-review.md). WorkManager timing, Doze, reboot, foreground-service timeout behavior, notifications, and OEM policy remain subject to device testing. Android's execution limits still apply; no unlimited-run guarantee is made.

## D3 — Production runtime decision

- `ExecutionGraphRuntime` and its watchdog/snapshot dependencies remain deliberately outside production wiring; comments now state that directly.
- Chat's typed durable-tool path calls `AgentLoopTaskRuntime` from `ChatViewModel`. A narrow `AgentLoopTaskStore` boundary permits a JVM test to invoke `createFor()` and assert the actual task/run/step ownership lifecycle without constructing Android Room. A source contract test additionally guards the ChatViewModel and ServiceLocator wiring.

## Verification record and limitation

- `git diff --check`: passed.
- `AndroidManifest.xml` XML parse and static wiring assertions: passed.
- Gradle unit tests/build and API 26/31/34/35/36 emulator/device matrix: **not run**. Gradle configuration stops before tasks because this environment has neither `ANDROID_HOME`/`ANDROID_SDK_ROOT` nor a valid `local.properties` Android SDK path. Therefore compilation, WorkManager TestDriver constraints/cancel-reschedule behavior, merged-manifest output, real process-death/reboot, Doze, notification display, and API-specific foreground-service behavior are not represented as passing.

## Files to verify when Android SDK/device runners are available

Run the complete `:app:testDebugUnitTest`, `:app:connectedDebugAndroidTest`, `:app:processDebugMainManifest`, `:app:lintDebug`, and `:app:assembleDebug` tasks. On API 26, 31, 34, 35, and 36, validate network/charging constraint down-up, user cancellation, task/run uniqueness, WorkManager restoration after process death and reboot, Doze, foreground notification permission behavior, and dataSync timeout handling. Inspect the merged manifest to ensure WorkManager's foreground service has the `dataSync` type and matching permission.
