---
id: google_search_console
name: Search Console
provider: Google
category: Google
authentication: OAuth2
status: PARTIAL
author: AIRI
website: https://workspace.google.com
---

# Google Search Console Connector

AIRI exposes this connector as a partial read-only Google OAuth adapter. Only declared scopes and capabilities may be used; credentialed validation remains required.

## Readiness and safety

`PARTIAL` is intentionally truthful. Credentials remain in encrypted storage and never appear in logs, UI state, Git, or build artifacts.

## Official provider

- Website: https://workspace.google.com
