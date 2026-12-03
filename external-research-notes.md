# External research notes — 2026-12-03

## Firebase

- Firestore Security Rules: `request.auth` carries Firebase Authentication identity; rules can compare `request.auth.uid` to a path/document owner and can use `get/exists` to evaluate membership documents. Rules are not filters, so queries must be constrained to satisfy the rule. Rule document access calls are limited to 10 for single-document/query requests and 20 for multi-document/transaction/batch requests; access calls can incur reads/billing. Source: https://firebase.google.com/docs/firestore/security/rules-conditions
- Callable Functions: Firebase callable SDKs automatically include Auth and App Check tokens when available; the trigger deserializes the body and validates tokens. The handler receives `request.auth` and should reject unauthenticated requests. App Check is recommended to reduce abuse. Source: https://firebase.google.com/docs/functions/callable
- Firebase pricing: Spark is no-cost and does not require a payment method; Blaze is pay-as-you-go and includes Spark no-cost usage. The pricing page lists Firestore no-cost quotas (1 GiB stored, 50K reads/day, 20K writes/day, 20K deletes/day, 10 GiB/month egress) and Cloud Functions no-cost allowance on Blaze (2M invocations/month, 400K GB-seconds, 200K CPU-seconds, 5 GB outbound; exact product/location billing remains subject to Google Cloud pricing). Source: https://firebase.google.com/pricing
- Cloud Functions deployment: functions can be emulated in any Firebase project, but deployment requires Blaze. Source: https://firebase.google.com/docs/functions/get-started
- Firestore quotas: free quota requires billing for extra quota; TTL deletes, PITR, backup, restore, clone require billing. Source: https://firebase.google.com/docs/firestore/quotas
- Firebase Auth: Firebase Authentication provides SDKs/backend identity and its ID token can be verified by a custom backend. Current docs show Spark limits of 3,000 DAUs for most providers after the documented Identity Platform upgrade context, while Blaze uses MAU pricing with a 50K no-cost tier for email/social/anonymous/custom. Verify exact project Auth product/plan before relying on these limits. Source: https://firebase.google.com/docs/auth

## Cloudflare

- Workers Free: 100,000 requests/day and 10ms CPU per invocation. Workers Paid has a $5/month account minimum; includes 10M requests/month and 30M CPU milliseconds before overage. D1 is available on Free with 5M rows read/day, 100K rows written/day, 5 GB storage and 10 databases. Source: https://developers.cloudflare.com/workers/platform/pricing/
- Storage selection: KV is suited to configuration/session data where immediate consistency is not required; R2 is object/blob storage with strong per-object consistency and no egress fees; Durable Objects provide strongly consistent transactional per-tenant/resource coordination; D1 is lightweight relational SQL. Source: https://developers.cloudflare.com/workers/platform/storage-options/
- R2: Standard storage is $0.015/GB-month, Class A $4.50/million, Class B $0.36/million, egress free; free tier 10 GB-month, 1M Class A and 10M Class B per month. Source: https://developers.cloudflare.com/r2/pricing/

## Implication for AIRI

- Keeping Firebase Auth and Firestore is technically compatible with a future non-Firebase backend because Firebase ID tokens can be verified by a custom backend, but the current repo has no Cloudflare verifier/binding or membership datastore.
- A zero-budget path is local/emulator tests and Firebase Spark for Auth/Firestore-only features; deployed Firebase callable functions and Secret Manager are not available on Spark. Moving only the broker to Cloudflare would add an identity verification boundary, a membership store, key/secret management, and a migration/dual-write problem; it is not a lower-change fix for the current missing membership source.


## Second review additions — 2026-12-03

- Cloudflare SQLite-backed Durable Objects are available on Workers Free. Free limits shown by the official pricing page include 100,000 requests/day, 13,000 GB-s/day duration, 5M rows read/day, 100K rows written/day, and 5 GB total stored data. If a free limit is exceeded, further operations of that type fail; limits reset daily. Source: https://developers.cloudflare.com/durable-objects/platform/pricing/
- Durable Objects limits: Free accounts allow 100 classes, 5 GB account storage, 8 MB combined key/value, 30 seconds default CPU per request (configurable up to 5 minutes active CPU), and 6 simultaneous outgoing connections/request. Source: https://developers.cloudflare.com/durable-objects/platform/limits/
- Firebase ID tokens can be verified on a custom backend with Admin SDK or a JWT library. A third-party verifier must validate RS256, key id, expiration, issued-at, audience, issuer, non-empty subject, signature, and rotate/caching public keys according to Cache-Control. ID-token verification identifies the authenticated subject; it does not establish project membership. Source: https://firebase.google.com/docs/auth/admin/verify-id-tokens
- Firebase App Check can protect a custom backend, but the backend must require and verify the App Check token; successful verification indicates origin from an app belonging to the Firebase project, not user/project membership. The official docs describe optional limited-use token consumption for replay protection, supported by specific Admin SDKs and requiring appropriate verifier permissions. Source: https://firebase.google.com/docs/app-check/custom-resource-backend
- Cloudflare's official storage guide describes KV as eventually consistent and appropriate only when immediate consistency is not required; Durable Objects provide strongly consistent transactional storage and global per-object uniqueness, while D1 is relational SQL. Source: https://developers.cloudflare.com/workers/platform/storage-options/
