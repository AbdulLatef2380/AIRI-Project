# P5-29 — Google Play Data safety (draft for the owner to confirm in Play Console)

Built from what the code does today. It is a draft: the Play form is the legal declaration, and the owner is
responsible for it. Items I could not confirm from code are marked **CONFIRM**.

## Facts taken from the code
- Network: `INTERNET`. Sensitive permissions: `CAMERA`, `RECORD_AUDIO`, `READ_CONTACTS`, `READ_CALENDAR`, `WRITE_CALENDAR`, `POST_NOTIFICATIONS`.
- Firebase: Auth, Firestore (remote-control sessions, purchase claims, account-deletion requests), App Check (Play Integrity), Analytics, Crashlytics.
- Analytics and Crashlytics are **off until the user opts in** (manifest defers Analytics; Crashlytics starts disabled; consent store defaults to false).
- `allowBackup=false`. OAuth tokens are encrypted on the device.
- Connector content goes to the provider the user connected. Prompts/context go to the AI provider the user picked (OpenAI-compatible endpoints, Gemini, voice realtime) unless a local model is used. **CONFIRM** exact provider list for the release.
- Account deletion: `processAccountDeletionRequest` Cloud Function exists. **CONFIRM** it is reachable in-app and covers every collection, because Play requires an in-app and a web deletion path.

## Declaration (proposed)
| Data type | Collected | Shared | Purpose | Optional | Note |
|---|---|---|---|---|---|
| Email / user ID (Firebase Auth) | yes | no | account, security | no | |
| Contacts | on-device read; sent to AI provider only when the user asks | yes if sent to the user's chosen AI provider | app functionality | yes | **CONFIRM** |
| Calendar | same as above | same | app functionality | yes | |
| Audio (voice) | yes when voice/realtime is used | yes (AI provider) | app functionality | yes | |
| Photos/files the user attaches | yes | yes (AI provider) | app functionality | yes | |
| Messages / emails / docs from connectors | processed, not stored on AIRI servers | yes if forwarded to the AI provider | app functionality | yes | Gmail not enabled in wave 1 |
| App interactions (Analytics) | only with consent | no | analytics | yes | |
| Crash logs / diagnostics | only with consent | no | stability | yes | |
| Purchase history (Play) | yes | no | purchases | no | **CONFIRM** billing is actually enabled; the release gate blocks it today |
| Device or other IDs | App Check/Play Integrity token | no | security, fraud prevention | no | |

Encryption in transit: yes. Deletion request: yes (**CONFIRM** above).
Google API Services User Data Policy: the policy page carries the Limited Use statement.
