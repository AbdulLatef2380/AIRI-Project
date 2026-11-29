# P2 — Shared OAuth engine (status)

Environment note: no Android SDK, no network, no Gradle cache. NOTHING below was compiled or executed.
Every row is "tests written / build not run / not tested on a device" unless stated.

## Item status (plan §6, P2)
| # | Item | State |
|---|---|---|
| 16 | Shared core: PKCE public client, App Link redirect + assetlinks, device-flow engine, encrypted vault, atomic refresh | Code + tests written. Desktop loopback NOT done (Android app only in this repo slice) |
| 17 | GitHub App Device Flow | Service layer + tests (`GithubDeviceFlowAuthorization`). NOT wired into `begin()`/UI; Broker path and `NotConfiguredGithubBrokerClient` left intact |
| 18 | Microsoft MSAL / Google AuthorizationClient with silent refresh | NOT done. Needs the MSAL dependency (network) and device verification; Google/Microsoft flows unchanged |
| 19 | Dropbox, Slack, Linear, GitLab, Airtable, Zoom, Notion MCP via the core | Slack, Linear, GitLab wired (begin + complete + refresh hook). Dropbox: spec only, existing connector flow kept. Airtable/Zoom: specs only (catalog COMING_SOON until P4 adapters). Notion MCP: NOT done (needs dynamic client registration) |
| 20 | Remove PAT/API_KEY from the default path | Strategy modes changed (gitlab/linear/slack -> PKCE; asana/todoist/figma -> Broker; Jira/Trello/ClickUp/Monday/Canva contracts corrected to confidential). Debug-only credential dialogs and all connector classes kept. New test guards the rule |

## What changed
New: `connector/oauth/engine/*` (transport, token set, vaults, DeviceFlowEngine, OAuthTokenRefresher, PkceProviderSpec(s), PkceAuthorizationUrl, PkceCodeExchanger, OAuthRedirectResolver, OAuthProviderConfigs), `connector/oauth/GenericPkceAuthorization.kt`, `connector/oauth/GithubDeviceFlowAuthorization.kt`, `public/.well-known/assetlinks.json.template`, `scripts/generate-assetlinks.sh`, tests under `test/.../connector/oauth/engine/`.
Modified (small, additive): `ConnectorAuthorizationManager` (generic PKCE begin/complete; credential gate no longer hides connectors that have an OAuth path), `ConnectorAuthStrategy`, `ProviderAdapterContract`, `ConnectorRolloutRegistry.isAuthorizationAvailable` (Connect is offered only when the build can complete OAuth), `ProviderTokenConnector` (optional fresh-token hook, default behaviour identical), `ConnectorBootstrap`, `ConnectorAuthManager` (`getTokenExpiryMs`), `OAuthCallbackUriPolicy` + `MainActivity` (verified https App Link accepted), `AndroidManifest.xml` (https App Link filter, autoVerify), `app/build.gradle.kts` (CI-supplied public IDs), `firebase.json` (hosting for assetlinks), updated `ConnectorAuthStrategyTest`, `ProviderAdapterContractTest`.

## CI / developer setup (public identifiers only, never a secret)
Gradle properties or env: `GITHUB_APP_CLIENT_ID`, `SLACK_CLIENT_ID`, `LINEAR_CLIENT_ID`, `GITLAB_CLIENT_ID`, `AIRTABLE_CLIENT_ID`, `ZOOM_CLIENT_ID`, `OAUTH_APP_LINK_HOST` (e.g. the Firebase Hosting domain).
Then: `scripts/generate-assetlinks.sh com.airi.assistant <Play App Signing SHA-256>` and `firebase deploy --only hosting`.
Until a Client ID (and, for HTTPS-only providers, the host) is set, the connector is shown as unavailable in release; debug keeps the legacy developer credential form.

## Verification (three separate scores)
| Area | Unit tests | Build | Real device |
|---|---|---|---|
| Engine, refresher, vaults, PKCE URL/exchange, redirect policy | written, NOT RUN | NOT RUN | not tested |
| Manager/strategy/rollout/bootstrap changes | updated tests written, NOT RUN | NOT RUN | not tested |
| App Link verification (assetlinks + autoVerify) | n/a | NOT RUN | not tested; needs a real domain + Play signing key |
| Slack/Linear/GitLab end-to-end sign-in | n/a | NOT RUN | not tested |

## Unverified provider assumptions (from the docs audit, must be tried on a device)
- Slack: custom scheme accepted with PKCE; rotated user-token refresh response shape (engine reads top-level fields, Slack may nest them under `authed_user`).
- Dropbox: refresh without a secret (kept disabled: `refreshWithoutSecret=false`) and `airi://` acceptance.
- Zoom/GitLab: loopback/custom-scheme acceptance (App Link first; custom scheme only in debug).
- Default read scopes for Slack/Linear/GitLab are minimal guesses from the catalog notes; check them against each provider's console.

## Open risks I could not remove here
- The code has never been compiled: expect a few compile fixes on the first Gradle run.
- Rotated-token loss: the engine persists before use and reports `StorageFailed`, but a process kill between the provider rotating and the encrypted commit still ends in NEEDS_REAUTH (by design, per plan §0 item 1).
