# P5-27 — Google first wave (written product decision)

Decision owner: product owner (@Ahmed), message of 2026-11-29. Recorded here so the code, the CI gate and the
store listing all point at one source.

## Decision
1. Google ships in waves. Wave 1 uses only scopes that avoid Google's restricted-scope verification and the
   annual security assessment (CASA).
2. **Gmail is not enabled** in release. It is shown as "pending Google review", not removed.
3. Drive: `drive.metadata.readonly` (what the catalog asks for today) is RESTRICTED per the audited plan, so the Drive
   surface is also pending in release. The wave-1 Drive path is `drive.file` **together with a file picker**; the picker
   is not implemented, so `drive.file` is defined (`ConnectorProviderScopes.GOOGLE_DRIVE_FILE`) but wired to nothing.
4. Calendar, Docs, Sheets, Tasks, Contacts stay in wave 1 (read-only scopes).
5. Every scope is checked against the Cloud Console before it is enabled (see "Verification gate").
6. Offline access (serverAuthCode via Broker) is deferred until the need is proven and tested.

## What the code does (done in this batch)
| Piece | File | Behaviour |
|---|---|---|
| Policy | `connector/GoogleScopeReleasePolicy.kt` | `gmail.readonly` and `drive.metadata.readonly` are RESTRICTED; every other scope is `UNVERIFIED` until the Console is read |
| UI gate | `ConnectorRolloutRegistry.isAuthorizationAvailable` | in release, no setup path for `google_gmail` / `google_drive` (existing "unavailable" state) |
| Start gate | `ConnectorAuthorizationManager.begin` | same rule for every caller; returns `integration_unavailable` |
| Debug builds | — | unchanged, so the adapters and tools stay testable. Nothing was deleted |
| Tests | `GoogleScopeReleasePolicyTest` | written, **not run** (no Gradle here) |

Not done on purpose: no new "pending Google review" failure code/string (it would touch four locales and pinned tests);
the user sees the existing "not available right now" state. Add a dedicated string when the UI is next touched.

## Verification gate (answers "check each scope before enabling it")
`docs/p5/google-scope-classification.json` holds one row per scope with `console_verified`. All rows are `false`
because nobody has read the Console from this environment.
`python3 scripts/google_scope_release_gate.py --strict` fails while any release-enabled scope is unverified
(run in `.github/workflows/p5_release_gate.yml`, manual). Current result:

```
PENDING: calendar.events.owned.readonly, contacts.readonly, documents.readonly,
         spreadsheets.readonly, tasks.readonly  -> sensitivity NOT verified in Cloud Console
```

## What the owner must do
1. Cloud Console > Google Auth Platform > Data Access: add the five scopes, read the sensitivity label for each, put it
   in the JSON (`classification`, `console_verified: true`, name, date).
2. If any turns out RESTRICTED, add it to `GoogleScopeReleasePolicy.documented`; the gate enforces this.
3. Sensitive scopes still need OAuth app verification before the 100-user cap / unverified-app screen goes away
   (submission tracked in `PROVIDER_SUBMISSIONS.md`).
4. Ask Google whether sending mail content to a remote LLM counts as "transfer to a server" before ever enabling Gmail.
