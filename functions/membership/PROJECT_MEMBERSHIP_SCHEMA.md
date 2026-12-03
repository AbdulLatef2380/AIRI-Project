# Project membership schema

## Source of truth

The broker authorization source of truth is the Admin SDK read of:

```text
projects/{serverProjectId}/members/{firebaseUid}
```

`serverProjectId` is a server-issued project identifier. A local Android `WorkspaceSession.sessionId` and a client-provided UID are not ownership or membership proofs.

An active member may also carry an explicit `permissions` array containing only `read`, `write`, and `delete`. For legacy records without this field, the repository preserves read/write access for OWNER/ADMIN/EDITOR, but never infers `delete` from a role. New owners receive an explicit delete grant; other members require an owner-managed grant. Broker revoke and acknowledgement operations require the independent `delete` permission.

## Member document

The member document must contain the following fields:

| Field | Type | Required | Allowed values / invariant |
|---|---|---:|---|
| `uid` | string | yes | Must equal the document ID and the authenticated Firebase UID represented by the path. |
| `role` | string | yes | `OWNER`, `ADMIN`, `EDITOR`, or `VIEWER`. |
| `state` | string | yes | Only `ACTIVE` can authorize broker access. `INVITED`, `SUSPENDED`, and `REMOVED` deny access. |
| `providers` | list of strings | no | Empty or absent means no provider-specific restriction; otherwise the requested provider must be listed. |
| `permissions` | list of strings | recommended | Subset of `read`, `write`, `delete`; `delete` is independent from role and write access. |
| `createdAt` | timestamp | recommended | Server timestamp. |
| `updatedAt` | timestamp | recommended | Server timestamp. |

The project document at `projects/{serverProjectId}` is also server-managed. Its lifecycle/state check must be added to the repository before production activation if projects can be suspended or deleted; absence of a project document must deny authorization.

## Security policy

- Clients have no read or write access to `projects/**` or `projects/**/members/**` through Firestore Rules.
- Membership writes are performed only by an authorized callable/Admin SDK path after checking the authenticated owner/admin against the existing project record.
- The broker reads membership server-side and fails closed on missing records, inactive state, malformed fields, or Firestore errors.
- `VIEWER` can perform read-only broker actions only by default. Write and delete are checked against the explicit permission set; neither is inferred from `ADMIN` or another role. Provider-specific scopes and connection ownership remain separate checks.
- Membership alone never grants use of another user's personal connection. Shared project connections and personal user connections must be represented and authorized separately by the connection record.

## Current implementation boundary

`functions/membership/project-membership.js` implements the member lookup and active-state/role/provider checks. It intentionally does not create or migrate documents, and it does not treat client fields as trusted claims. A production rollout still requires an independently approved project lifecycle and membership-management callable plus emulator tests for owner transfer, removal, suspension, project deletion, and cross-project access.
