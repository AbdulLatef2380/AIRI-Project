# One-tap hosted MCP connectors (Notion, Linear)

Code: `app/src/main/java/com/airi/assistant/connector/mcp/remote/`.

Flow: tap Connect, choose an access level, approve in the browser. AIRI discovers the server's OAuth
metadata, registers itself (RFC 7591), signs in with PKCE S256 and lists the server's tools. No Client ID,
secret or AIRI backend.

- Redirect: the App Link (`OAUTH_APP_LINK_HOST`) is tried first, then `airi://oauth/callback`.
- Reads run directly; writes need a per-action approval; tools named delete/trash/archive/remove/destroy/purge
  also need the delete grant.
- Tokens are stored encrypted under `mcp_<runtime id>`. They are not valid for the providers' REST APIs.
- Replaces the Notion integration-token connector and, at runtime, the Linear REST connector. Users of
  either must connect again.

## Add another server

Add a `McpServerSpec` in `McpServerSpecs` and point the catalog surface at its runtime id. The server must
support dynamic client registration and authorize on the same host as its MCP URL. Check
`ManualCredentialEntryPolicy`, `ConnectorRolloutRegistry` and `ConnectorAuthStrategies` for that id.

## Not yet verified

- An Android build and the existing unit tests (no Android SDK where this was written).
- A real sign-in with Notion or Linear, including whether each accepts the redirect URI at registration
  and at the authorization page.

`RemoteMcpTest` covers the protocol and sign-in logic against an in-memory server.
