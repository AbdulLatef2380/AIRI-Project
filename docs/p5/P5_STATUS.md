# P5 — Provider reviews and release (status, 2026-11-29)

Environment: no Android SDK, Gradle cache, device, provider accounts or domain. Python gates were EXECUTED;
Kotlin was written, brace-checked and **not compiled**; no test run on a device.

| # | Item | Done here | Tests | Build | Real device | Blocked on |
|---|---|---|---|---|---|---|
| 27 | Google wave-1 decision | **Written** (`GOOGLE_FIRST_WAVE_DECISION.md`) and enforced: Gmail + Drive metadata pending in release (`GoogleScopeReleasePolicy`) | Kotlin test written, NOT RUN. `google_scope_release_gate.py` EXECUTED: reports 5 scopes unverified, `--strict` fails by design | NOT RUN | not tested | owner must read the 5 scope labels in Cloud Console |
| 28 | Provider submissions | **Not submitted.** Tracker with prerequisites (`PROVIDER_SUBMISSIONS.md`) | n/a | n/a | n/a | developer accounts, domain, legal entity, privacy URL |
| 29a | Privacy policy per OAuth scope | `public/privacy.html` (en+ar), `PRIVACY_SCOPE_MATRIX.md`; `privacy_policy_gate.py` EXECUTED: 27 scopes covered; `--strict` fails (3 placeholders) | gate passes | n/a | n/a | owner fills `__LEGAL_ENTITY__`, `__PRIVACY_EMAIL__`, `__EFFECTIVE_DATE__`; legal review; deploy hosting |
| 29b | Play Data Safety statement | Draft (`PLAY_DATA_SAFETY_DRAFT.md`), 3 items marked CONFIRM | n/a | n/a | n/a | owner submits in Play Console |
| 29c | Real release build with Client IDs from CI | `p5_release_gate.yml` (manual), `release_connector_config_gate.py`, `apk_secret_scan.py` wired into `android_build.yml`. Scripts EXECUTED on synthetic input (clean/dirty APK, secret-in-env) | scripts pass | **release build NOT RUN** | **not tested** | Client IDs as repo variables, Play signing key, assetlinks.json, signing secrets (`SIGNING_SECRETS_BLOCKED`) |

## Not done, and why
- A release that "connects every declared connector on a real device" (plan #29 criterion) cannot be shown here. Until a
  signed build with real Client IDs is run on a device, no connector may be called complete (plan §7).
- Nothing from P0–P4 was re-verified or compiled. Their "NOT RUN" status stands.

## Changes outside docs
`GoogleScopeReleasePolicy.kt` (new), `ConnectorProviderScopes.kt` (+1 constant), `ConnectorRolloutRegistry.kt` and
`ConnectorAuthorizationManager.kt` (one guard each), `GoogleScopeReleasePolicyTest.kt` (new), three scripts, one new
workflow, small additions to `android_build.yml` and `fast_pr.yml`. No connector, tool or auth path was removed.
