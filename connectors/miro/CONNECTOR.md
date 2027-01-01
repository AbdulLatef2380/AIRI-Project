---
id: miro
name: Miro
provider: Miro
category: Design
authentication: MCP
status: PARTIAL
author: AIRI
website: https://developers.miro.com/docs/miro-mcp
---

# Miro Connector

AIRI exposes this connector as a partial MCP adapter. Only capabilities implemented and approved by the runtime may be offered; provider credentials and workspace validation remain required.

## Readiness and safety

`PARTIAL` is intentionally truthful. Read operations require authorization. Write or administrative operations require explicit permission and confirmation. Credentials must remain in encrypted storage and never appear in logs, UI state, Git, or build artifacts.

## Official provider

- Website: https://developers.miro.com/docs/miro-mcp
