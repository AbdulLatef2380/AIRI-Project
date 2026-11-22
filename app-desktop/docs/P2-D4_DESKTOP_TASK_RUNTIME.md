# P2-D4 — Desktop durable-task foundation

## Shared contract and persistence

`core-domain` now defines the platform-neutral task snapshot, typed ordered lifecycle event, checkpoint format/version, `TaskStore` port, and conservative process-restart recovery policy in common source. The contract is schema-compatible by intent for platform adapters; the existing Android `DurableTaskRoomStore` was not modified or wired to this port, and no Android-to-common conversion adapter is claimed here. Desktop uses its own SQLite database at `~/.airi-desktop/tasks.sqlite`, with SQLite `user_version` 1, task/checkpoint/event tables, foreign keys with cascade deletion, status/event indexes, transactionally coupled task changes and events, and revision-based compare-and-set updates.

Task summaries and checkpoints are bounded text fields. The contract has no credentials or attachment/blob columns, and typed events have no arbitrary detail field. Callers must keep summaries/checkpoints redacted and omit secrets and large data; this layer cannot inspect opaque checkpoint text for secrets.

## Scheduler and restart policy

The desktop scheduler is process-local and independent of Android WorkManager. It accepts only a pluggable `DesktopTaskRunner`; it does not create a model runtime. On startup it changes persisted `RUNNING` tasks to `PAUSED` and records `RECOVERED_PAUSED`. It never replays a checkpoint or automatically repeats an operation that may already have caused an external side effect. Queued tasks are claimed once only when a runner is installed. The current application installs no runner, so the scheduler can persist/reconcile tasks but does not execute model work.

On window close, `DesktopAgent` stops scheduler admission, signals active runners cooperatively, waits up to the configured bound (2 seconds by default), persists remaining running tasks as paused with their latest accepted checkpoint, requests executor interruption on timeout, and closes the store best-effort. Arbitrary runner code and external side effects cannot be forcibly rolled back; a timeout is reported, not presented as successful cancellation. Database close is best effort during shutdown.

**Closing AIRI Desktop stops its task execution. There is no operating-system daemon/service, background process guarantee, or execution after the application exits.** Android remains a separate app lifecycle using its existing Room and WorkManager infrastructure; sharing those implementations is out of scope here.
