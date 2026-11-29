# AIRI Connector Architecture v2 — P0 status (2026-11-29)

Scope: P0 only. P1/P2/P3/Broker not started.
Three separate grades per item (an item is NOT complete from a code change alone):

| # | Item | Code | Unit tests written | Tests run | Build | Real device |
|---|------|------|--------------------|-----------|-------|-------------|
| 1 | Per-provider `OAuthCallbackCompleted(provider, outcome)`, `error` handling (A1/A2) | done | yes | not run | not run | not tested |
| 2 | `singleTop` + `setIntent` + dispatch (A3) | done | contract test | not run | not run | not tested |
| 3 | No auto-start on screen entry (A4) | done | contract test | not run | not run | not tested |
| 4 | Per-reason error messages (A5) | done | yes | not run | not run | not tested |
| 5 | Hide "continue setup" when unavailable (A6) | done | contract test | not run | not run | not tested |
| 6 | Developer config out of user UI | done (this session, `ManualCredentialEntryPolicy`) | yes | not run | not run | not tested |
| 7 | Refresh on ON_RESUME for all connectors (A9) | done | contract test | not run | not run | not tested |
| 8 | No disconnect on profile change; Google restore does not downgrade (A8) | done | yes | not run | not run | not tested |

Why "not run": this session had no Android SDK, no Gradle dependency cache and the egress proxy
blocked Maven/Google/Gradle hosts. Nothing here was compiled. Run
`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` before accepting P0.

## Behaviour change to confirm (item 6)
In release builds the pasted-credential dialogs are no longer offered for: gitlab, linear, slack,
discord, asana, todoist, figma, notion, notion_mcp. They show "Unavailable right now" until their
OAuth path exists (P2/P3). Telegram is unchanged (no OAuth exists for it). Debug builds keep the
dialogs. To revert: empty `ManualCredentialEntryPolicy.restrictedConnectorIds`. No code was deleted.

## Repo-state note
The uploaded zip had commit 4791beb (P0) whose working tree had been reverted to baseline for the
15 modified files. The tree was restored to that commit (reverted diff saved as a patch, identical to
baseline) and then reviewed, not rewritten.
