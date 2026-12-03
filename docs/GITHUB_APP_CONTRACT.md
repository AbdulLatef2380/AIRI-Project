# AIRI GitHub App Contract

This contract is separate from the existing GitHub OAuth adapter. The OAuth adapter must not be used as evidence that the GitHub App path is configured.

## Contract

A GitHub App connection is identified by `subjectUid + serverProjectId + providerId=github_app + connectionId`. The connection metadata stores only the installation id, GitHub account metadata, an explicit repository allow-list, permissions, lifecycle state, and versioned timestamps. The persisted `keyHash` is recomputed and checked on every read/write. It never stores an installation access token, private key, JWT, or webhook secret.

The server creates the GitHub App JWT with RS256. The App ID is a runtime parameter and the private key is read only from the `GITHUB_APP_PRIVATE_KEY` Secret Manager parameter. Neither value is accepted from Android or returned by a callable.

Every token request requires an installation id and a non-empty explicit `owner/name` repository allow-list. The server first verifies the installation and then asks GitHub for an installation token restricted to that list and to the contract permissions (`contents: read`, `metadata: read`). A response that omits a requested repository or adds a repository outside the requested list is rejected. GitHub installation tokens are returned only inside the existing AIRI HPKE device envelope and are bound to user, server project, connection, operation, and repository selection.

The client never sends a plaintext GitHub token back to AIRI. Local revoke changes the connection state to `REVOKED` immediately and blocks subsequent issuance. Refresh performs a real installation health request before updating the versioned expiry metadata. Remote installation removal remains a GitHub installation action; the signed webhook boundary reconciles `installation.deleted`, `installation.suspend`, and repository removal events into `REMOVED`, `SUSPENDED`, or `AMBIGUOUS` states. A removed state is terminal and cannot be reopened by a later webhook. If a GitHub side effect succeeds but metadata persistence or token cleanup fails, the callable returns an `aborted` error and automatic retry is forbidden until reconciliation.

## Callable boundary

- `githubAppConnect`: membership `write`; verifies the installation and creates a scoped token.
- `githubAppRefresh`: membership `read`; reissues a scoped token from stored metadata without receiving a token from the client.
- `githubAppStatus`: membership `read`; returns a client-safe projection only (never `installationId`, `keyHash`, private key, JWT, or token).
- `githubAppRevoke`: membership `delete`; blocks local use and does not accept a plaintext token.
- `githubAppRemoveInstallation`: owner-only operation with explicit confirmation. It calls GitHub's JWT-authenticated `DELETE /app/installations/{installation_id}` endpoint and refuses to remove an installation still used by another active AIRI connection.
- `githubAppWebhook`: validates `X-Hub-Signature-256` against the raw request bytes before parsing the payload.

All callables require Firebase Auth and App Check. Provider text and private response bodies are mapped to stable AIRI error codes.

## External activation gate

The path remains unavailable until all of the following are configured and reviewed outside source control:

1. A GitHub App with the contract permissions and webhook endpoint is registered.
2. `GITHUB_APP_ID`, `GITHUB_APP_PRIVATE_KEY`, and `GITHUB_APP_WEBHOOK_SECRET` are configured as Firebase runtime parameters/secrets.
3. The runtime service account can read only the required Secret Manager secrets.
4. The webhook URL is configured for the `installation` and `installation_repositories` events.
5. A real installation and a device test prove selected-repository access, rejection of an unselected repository, token expiry, installation removal, and cross-project isolation.

No provider release flag is changed by this implementation, and no live GitHub installation or credential is claimed as tested by the local suite.
