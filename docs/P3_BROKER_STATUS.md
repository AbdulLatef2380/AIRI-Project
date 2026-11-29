# P3 — Generic OAuth Broker (status)

Environment: no Android SDK, no Gradle cache, no network, no real device. Server code WAS executed
(Node 22, `node --test`, 27 tests pass). Kotlin code was NOT compiled and its tests were NOT run.

## Naming (accurate)
"No permanent credential storage, with temporary operation state and leases." The Broker keeps no
access/refresh token anywhere. It keeps: operation records (idempotency + HPKE-sealed result, TTL
<= 15 min, deleted on device ack), refresh leases (60 s), rate counters. All three Firestore
collections (`brokerOperations`, `brokerLeases`, `brokerRate`) are closed to clients by
`firestore.rules` and expire via TTL on `expiresAt` (`firestore.indexes.json`).

## Crypto correction applied
X25519 is only key agreement. Results are sealed with HPKE (RFC 9180 base mode,
DHKEM(X25519,HKDF-SHA256) + HKDF-SHA256 + ChaCha20-Poly1305) to a ONE-TIME device key, and the HPKE
`info` binds kind, uid, provider, connection, operationId and SHA-256 of the submitted code/token
(`broker/canonical.js` == `BrokerCanonical.kt`, same pinned string in both tests).

## Score per item (three separate scores)
| # | Item | Unit tests | Build | Real device |
|---|------|-----------|-------|-------------|
| 21 | Functions: exchange / refresh / revoke / ack, allow-list, rate limit, App Check + Auth, no-secret logs | **PASS (Node, 27)** | n/a (not deployed; no firebase packages installed here, `callables.js` only syntax-level unverified) | not tested |
| 21 | Firestore rules / TTL | static test PASS; rules NOT run in emulator | n/a | not tested |
| 22 | Android client: service, pending store, Tink key, callable API, wiring | written, NOT RUN | NOT RUN | not tested |
| 23 | Box -> Asana/Todoist active in client; Jira/Trello/ClickUp/Monday/Canva server data only | Box/Asana/Todoist: written, NOT RUN | NOT RUN | not tested |

## What the server tests prove (executed)
RFC 7748 and RFC 5869 vectors for the primitives; HPKE round trip, tamper/wrong-info/wrong-key
rejection; sealed result opens only with the device key; idempotent replay (provider called once);
other user replaying an operationId gets a conflict; concurrent refresh -> `lease_held`; transient
failure leaves no trace; `invalid_grant` is final; `invalid_client` is NOT reported as user re-auth;
redirect/provider allow-list; storage dump contains no plaintext token/code/secret; logs contain
only the closed vocabulary. A mutation check (lease disabled) made the lease test fail.

## NOT verified (must be done before enabling any provider)
1. **HPKE interop**: my Node HPKE vs Tink on Android was never run together. I did not check my
   implementation against the RFC 9180 Appendix A vectors (could not recall them reliably; no
   network). Do this first: seal on the server, open with Tink on a device.
2. **Tink API names** (`HpkeParameters`, `TinkProtoKeysetFormat`, `KeysetHandle.generateNew`) and
   version 1.15.0 are from memory, never compiled.
3. **Every provider endpoint in `providers.js`** is `docsChecked:false` (written from knowledge, not
   from a page opened here). Trello's new OAuth endpoints are unknown, so it cannot be enabled.
   Todoist/Figma/Monday/ClickUp details in particular need checking. Box/Asana/Todoist authorize
   URLs and scope parameters in `BrokerProviderSpec.kt` likewise.
4. `consumeAppCheckToken` + limited-use tokens + callable-over-HTTP headers
   (`Authorization`, `X-Firebase-AppCheck`) against the deployed functions.
5. App Check on debug builds: only Play Integrity is installed; debug builds fail closed
   (`app_check_unavailable`) until a debug provider is registered.
6. Residual risk by design: a crash between the provider answering and the sealed result being
   written (`complete`) loses a rotated token -> NEEDS_REAUTH. Bounded by provider windows
   (Jira 10 min, Todoist 60 s); not an absolute guarantee.
7. Figma is intentionally NOT activated in the client: its adapter sends `X-Figma-Token`, which an
   OAuth token does not use. Zapier stays blocked (release policy).

## Enabling Box (in order)
1. Compare `providers.js` box entry with Box's OAuth docs; set `docsChecked: true`.
2. `functions/.env`: `BROKER_ENABLED_PROVIDERS=box`, `BROKER_APP_LINK_HOST`, `BROKER_BOX_CLIENT_ID`;
   `firebase functions:secrets:set BROKER_BOX_CLIENT_SECRET`; enable Firestore TTL; deploy functions + rules + hosting (assetlinks).
3. Android CI: `brokerBaseUrl=https://us-central1-<project>.cloudfunctions.net`, `boxClientId`, `oauthAppLinkHost`.
4. Prove HPKE interop, then a real-device Connect/refresh/kill-during-browser test; only then the next provider.

## Changes (additive; legacy Box broker path is kept when BROKER_BASE_URL is blank)
New: `functions/broker/*`, `functions/test/*`, `functions/.env.example`, `connector/oauth/broker/*`, tests under `test/.../oauth/broker/`.
Modified: `functions/index.js` (one `Object.assign` line), `functions/package.json` (test script), `firestore.rules`, `firestore.indexes.json`, `ConnectorAuthorizationManager`, `ConnectorBootstrap`, `BoxConnector` (optional hook), `ConnectorRolloutRegistry`, `OAuthRedirectResolver` (overload), `AIRIApplication` (App Check install), `app/build.gradle.kts`, `libs.versions.toml`.
Not touched: P0/P1/P2 behavior, any connector removal, debug credential dialogs.
