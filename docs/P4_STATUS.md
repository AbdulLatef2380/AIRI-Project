# P4 — Feature completeness (status, batch 1)

Environment: no Android SDK/Gradle/network/device. Python drift check and Node broker tests were
EXECUTED. Kotlin changes and tests were written but NOT compiled or run.

| # | Item | State | Unit tests | Build | Real device |
|---|------|-------|-----------|-------|-------------|
| 25 | Useful read for every identity-only connector (GitLab, Linear, Slack, Discord, Asana, Todoist, Figma) | DONE in code: named read actions (`ReadAction`) | written, NOT RUN | NOT RUN | not tested |
| 24 | Adapters for COMING_SOON connectors | PARTIAL: **Airtable and Zoom done** (PKCE, no Broker). Jira, Trello, ClickUp, Monday, Canva, Google Meet NOT started | written, NOT RUN | NOT RUN | not tested |
| 26 | Drift check catalog / rollout / adapters / CONNECTOR.md | DONE, wired into `fast_pr.yml` | **EXECUTED, passes** (`scripts/check_connector_drift.py`) | n/a | n/a |

## What changed
- `ProviderTokenConnector`: `ReadAction` (own agent action, https only, read only). Placeholders in
  URLs are filled only from parameters that fully match a regex and are percent-encoded; `%LIMIT%`
  in a GraphQL body is a bounded integer. New actions: GitLab `issues_assigned`, Linear
  `issues_assigned`, Asana `workspaces` + `tasks_assigned`, Todoist `projects`, Slack `users`,
  Figma `file`, Airtable `read` (bases), Zoom `read` (upcoming meetings).
- **Defects found in P2 and fixed**: an OAuth access token was sent in the personal-token header
  (GitLab `PRIVATE-TOKEN`, Linear raw `Authorization`, Figma `X-Figma-Token`), which those providers
  do not accept for OAuth tokens. The header is now chosen by the token's own prefix
  (`glpat-`, `lin_api_`, `figd_`), else `Authorization: Bearer`. GitLab `read` also listed every
  public project; it now uses `membership=true`.
- Airtable/Zoom: catalog `soon` -> real adapter, rollout live list, OAuth-only (added to
  `ManualCredentialEntryPolicy`), Airtable default scope `schema.bases:read`, Zoom scopes come from the
  app registration. Pinned tests updated (counts 7->9, restricted set, contracts, strategy modes).
- 21 stale `CONNECTOR.md` statuses corrected; `bitbucket` is the one explicit, explained drift.

## NOT verified
1. All endpoints, scope names and header rules above come from the author's knowledge, not live pages
   (Airtable bases list, Zoom meetings, Asana tasks query, Linear `assignedIssues`, GitLab issues).
2. Figma is still not enabled for Connect Account (authorize URL/scopes unverified); its header is fixed.
3. Token-prefix header rule: an old GitLab PAT without `glpat-` would be sent as Bearer and rejected.
4. Airtable/Zoom redirect: Airtable needs HTTPS App Link; Zoom's acceptance of any redirect form is unverified.

## Deferred on purpose (not started)
Jira (needs `cloudid` discovery), Trello (new OAuth endpoints unknown), ClickUp, Monday, Canva
(all strategy D: need the P3 Broker proven on a device first) and Google Meet (restricted Drive scopes
for recordings). Next gate: P3 Broker HPKE interop + Box device test.
