# P5-28 — Provider reviews and submissions (tracker)

**Nothing below has been submitted.** Submissions need the owner's developer accounts, domain and legal entity, none
of which exist in this environment. This file is the work list with the prerequisites, so the applications can start the
day the inputs exist. Facts come from the audited plan (2026-11-29); anything the plan marked unverified is marked here too.

Status values: `NOT SUBMITTED` · `BLOCKED (input)` · `DECISION`.

| Provider | Action | Status | Needs from owner | Lead time (plan) |
|---|---|---|---|---|
| Google | OAuth consent screen + sensitive-scope verification for Calendar/Docs/Sheets/Tasks/Contacts | NOT SUBMITTED | privacy policy URL (see `public/privacy.html`), verified domain, app name/logo, scope justifications, demo video | not stated in pages read |
| Google | Restricted scopes (Gmail, Drive metadata): verification + CASA | DECISION: deferred (wave 1 excludes them) | — | unknown, cost not stated |
| Microsoft | Publisher Verification | BLOCKED (input) | Cloud Partner Program account, verified publisher domain; Entra app registered with a work account | "usually minutes" once prerequisites exist |
| Dropbox | Production approval | NOT SUBMITTED | request **before** user #50 is linked (then a 2-week window starts, app frozen after) | ~ 2 weeks |
| Zoom | Public app review | NOT SUBMITTED | listing assets, privacy/terms URLs; redirect form acceptance is unverified | unknown |
| Canva | Public app review | NOT SUBMITTED (adapter not built, strategy D) | after Broker device proof | unknown |
| Figma | Public app review | NOT SUBMITTED (not enabled for Connect) | authorize URL/scopes unverified first | unknown |
| Asana | Directory listing review (optional) | NOT SUBMITTED | "any workspace" works without it | unknown |
| Todoist | Public distribution review | NOT SUBMITTED | after Broker proof | ~10 working days |
| Slack | Marketplace listing | DECISION | unlisted apps: `conversations.history` limited to 1 request/min; decide before wave 1 ships message reading | unknown |
| Airtable | Terms/privacy URLs + support email (else `access_denied`) | BLOCKED (input) | the three values | unknown |
| Box | Per-organisation admin approval; no Box review documented | n/a | instructions for org admins | — |
| Linear | none documented | n/a | workspace admin may need to approve | — |
| Notion | Public integration, "Any workspace" (not changeable later); MCP dynamic registration | NOT SUBMITTED | decide before creating the integration | — |
| GitHub / GitLab | none documented | n/a | create apps with the settings in plan §3 | — |
| Telegram | Official bot via BotFather | NOT SUBMITTED | decide on Business Bot | — |

## Shared inputs that block several rows
- Public **privacy policy URL** and **terms URL** → `public/privacy.html` is drafted; placeholders must be filled, then deploy hosting.
- **Domain** for App Links / `assetlinks.json` (plan decision 3; defaults to the Firebase Hosting domain).
- **Play App Signing SHA-256** for `scripts/generate-assetlinks.sh` and the Google Android client.
- Legal entity name and a monitored support/privacy email.

## Verified vs unverified in the table
The lead times and prerequisites are copied from the plan, which itself says it did not reopen every page. Re-check a
row on the provider's page before relying on it; the plan lists Dropbox refresh without a secret and Slack custom-scheme
acceptance as cells to prove by experiment.
