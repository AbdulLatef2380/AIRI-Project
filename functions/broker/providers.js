'use strict';
/**
 * Provider facts are source-backed contract metadata, not proof of a live adapter.
 * All providers stay release-blocked until credentialed lifecycle and device evidence pass.
 * Official documentation for the eight Section 4 additions was reviewed on 2026-12-03.
 */
const VERIFIED_BUT_BLOCKED = Object.freeze({
  docsChecked: true,
  evidenceStatus: 'DOCS_VERIFIED',
  releaseStatus: 'BLOCKED',
  enabledInRelease: false,
});

const scope = (id, permission, description) => Object.freeze({ id, permission, description, implies: [] });
function provider(spec) {
  return Object.freeze({ ...VERIFIED_BUT_BLOCKED, ...spec, officialDocs: Object.freeze(spec.officialDocs) });
}

const PROVIDERS = Object.freeze({
  box: provider({
    authorizeUrl: 'https://account.box.com/api/oauth2/authorize',
    tokenUrl: 'https://api.box.com/oauth2/token', refreshUrl: 'https://api.box.com/oauth2/token',
    revokeUrl: 'https://api.box.com/oauth2/revoke', healthUrl: 'https://api.box.com/2.0/users/me', healthMethod: 'GET',
    clientAuth: 'body', tokenClientAuth: 'body', revokeClientAuth: 'body', requestFormat: 'form', pkce: false,
    rotatesRefreshToken: true, refreshGraceSeconds: 0, accessTokenLifetimeSeconds: 3600,
    refreshTokenLifetimeSeconds: 60 * 24 * 60 * 60, refreshTokenSingleUse: true, revokeAccepts: 'ACCESS_TOKEN',
    scopeCatalog: Object.freeze([scope('root_readonly', 'READ', 'Read-only access to Box content.'), scope('root_readwrite', 'WRITE', 'Read and write Box content.')]),
    // Box's reviewed Get Me reference does not state a minimum scope.
    healthRequiredScopes: Object.freeze([]),
    officialDocs: [
      'https://developer.box.com/guides/authentication/oauth2', 'https://developer.box.com/reference/get-authorize',
      'https://developer.box.com/reference/post-oauth2-token', 'https://developer.box.com/reference/post-oauth2-token--refresh',
      'https://developer.box.com/reference/post-oauth2-revoke', 'https://developer.box.com/guides/authentication/tokens/refresh/',
      'https://developer.box.com/guides/api-calls/permissions-and-errors/expiration',
      'https://developer.box.com/guides/api-calls/permissions-and-errors/scopes', 'https://developer.box.com/reference/get-users-me',
    ],
  }),
  asana: provider({
    authorizeUrl: 'https://app.asana.com/-/oauth_authorize', tokenUrl: 'https://app.asana.com/-/oauth_token',
    refreshUrl: 'https://app.asana.com/-/oauth_token', revokeUrl: 'https://app.asana.com/-/oauth_revoke',
    healthUrl: 'https://app.asana.com/api/1.0/users/me', healthMethod: 'GET', healthRequiredScopes: ['users:read'],
    clientAuth: 'body', tokenClientAuth: 'body', revokeClientAuth: 'body', requestFormat: 'form', pkce: true,
    pkcePolicy: 'OPTIONAL_S256', pkceRequiredRedirectKinds: Object.freeze(['LOOPBACK', 'CUSTOM_SCHEME']),
    rotatesRefreshToken: false, refreshRotationPolicy: 'UNKNOWN', refreshGraceSeconds: 0,
    revokeAccepts: 'REFRESH_TOKEN', revokeBehavior: 'Revoking the refresh token also revokes associated bearer tokens.',
    scopeCatalog: Object.freeze([
      scope('users:read', 'READ', 'Read user profile information.'), scope('tasks:read', 'READ', 'Read tasks.'),
      scope('tasks:write', 'WRITE', 'Create and update tasks.'), scope('tasks:delete', 'DELETE', 'Delete tasks.'),
      scope('projects:read', 'READ', 'Read projects.'), scope('projects:write', 'WRITE', 'Create and update projects.'),
      scope('workspaces:read', 'READ', 'Read workspaces.'),
    ]),
    errorMappings: Object.freeze([
      { providerCondition: 'HTTP 401 invalid or missing authentication', airiCode: 'reauthorization_required' },
      { providerCondition: 'HTTP 403 or forbidden_scopes', airiCode: 'scope_insufficient' },
      { providerCondition: 'HTTP 429 with Retry-After', airiCode: 'provider_unavailable' },
      { providerCondition: 'HTTP 5xx', airiCode: 'provider_unavailable' },
    ]),
    officialDocs: ['https://developers.asana.com/docs/oauth', 'https://developers.asana.com/docs/oauth-scopes',
      'https://developers.asana.com/docs/authentication', 'https://developers.asana.com/docs/errors',
      'https://developers.asana.com/docs/rate-limits', 'https://developers.asana.com/reference/getuser'],
  }),
  todoist: provider({
    authorizeUrl: 'https://app.todoist.com/oauth/authorize', tokenUrl: 'https://api.todoist.com/oauth/access_token',
    refreshUrl: 'https://api.todoist.com/oauth/access_token', revokeUrl: 'https://api.todoist.com/api/v1/revoke',
    healthUrl: 'https://api.todoist.com/api/v1/user', healthMethod: 'GET', healthRequiredScopes: ['user:read'],
    clientAuth: 'body', tokenClientAuth: 'body', revokeClientAuth: 'basic', requestFormat: 'form', pkce: true,
    pkcePolicy: 'OPTIONAL_S256', rotatesRefreshToken: true, refreshRotationPolicy: 'ROTATES', refreshGraceSeconds: 60,
    refreshTokenSingleUse: true, preserveRefreshTokenWhenOmitted: true, revokeAccepts: 'ACCESS_TOKEN', revokeBehavior: 'Documented RFC 7009 revoke endpoint accepts an access token; refresh-family invalidation is not asserted.',
    scopeCatalog: Object.freeze([
      scope('task:add', 'WRITE', 'Add new tasks without reading existing data.'), scope('user:read', 'READ', 'Read user information.'),
      scope('data:read', 'READ', 'Read application data.'), scope('data:read_write', 'WRITE', 'Read and write application data.'),
      scope('data:delete', 'DELETE', 'Delete application data.'), scope('project:delete', 'DELETE', 'Delete projects.'),
      scope('backups:read', 'READ', 'List backups; downloading requires data:read_write.'),
    ]),
    errorMappings: Object.freeze([
      { providerCondition: '401 UNAUTHORIZED / invalid_token', airiCode: 'reauthorization_required' },
      { providerCondition: 'insufficient scope', airiCode: 'scope_insufficient' },
      { providerCondition: '429 and Retry-After/retry_after present', airiCode: 'provider_unavailable' },
      { providerCondition: 'invalid_grant after refresh replay/expiry', airiCode: 'reauthorization_required' },
    ]),
    officialDocs: ['https://developer.todoist.com/api/v1/authorization.md', 'https://developer.todoist.com/api/v1/request-limits.md',
      'https://developer.todoist.com/api/v1/user.md', 'https://developer.todoist.com/api/v1/introduction.md'],
  }),
  figma: provider({
    authorizeUrl: 'https://www.figma.com/oauth', tokenUrl: 'https://api.figma.com/v1/oauth/token',
    refreshUrl: 'https://api.figma.com/v1/oauth/refresh', revokeUrl: null,
    healthUrl: 'https://api.figma.com/v1/me', healthMethod: 'GET', healthRequiredScopes: ['current_user:read'],
    clientAuth: 'basic', tokenClientAuth: 'basic', requestFormat: 'form', pkce: true, pkcePolicy: 'OPTIONAL_S256',
    rotatesRefreshToken: false, refreshRotationPolicy: 'REUSE_REFRESH_TOKEN', refreshGraceSeconds: 0,
    noRevoke: true, revokeAccepts: 'NONE', revokeBehavior: 'No OAuth revoke endpoint was found in the official documentation reviewed; local credential deletion remains mandatory.',
    scopeCatalog: Object.freeze([
      scope('current_user:read', 'READ', 'Read the authenticated user.'), scope('file_content:read', 'READ', 'Read file content.'),
      scope('file_metadata:read', 'READ', 'Read file metadata.'), scope('file_comments:read', 'READ', 'Read file comments.'),
      scope('file_comments:write', 'WRITE', 'Create or modify file comments.'),
    ]),
    errorMappings: Object.freeze([
      { providerCondition: 'HTTP 401 invalid/expired credential', airiCode: 'reauthorization_required' },
      { providerCondition: 'HTTP 403 permission or scope denied', airiCode: 'scope_insufficient' },
      { providerCondition: 'HTTP 429 with Retry-After', airiCode: 'provider_unavailable' },
      { providerCondition: 'HTTP 5xx', airiCode: 'provider_unavailable' },
    ]),
    officialDocs: ['https://developers.figma.com/docs/rest-api/oauth-apps/', 'https://developers.figma.com/docs/rest-api/authentication/',
      'https://developers.figma.com/docs/rest-api/scopes/', 'https://developers.figma.com/docs/rest-api/errors/',
      'https://developers.figma.com/docs/rest-api/rate-limits/'],
  }),
  jira: provider({
    authorizeUrl: 'https://auth.atlassian.com/authorize', tokenUrl: 'https://auth.atlassian.com/oauth/token',
    refreshUrl: 'https://auth.atlassian.com/oauth/token', revokeUrl: null,
    healthUrl: 'https://api.atlassian.com/oauth/token/accessible-resources', healthMethod: 'GET', healthRequiredScopes: [],
    clientAuth: 'body', tokenClientAuth: 'body', requestFormat: 'json', pkce: false, pkcePolicy: 'UNVERIFIED',
    rotatesRefreshToken: true, refreshRotationPolicy: 'ROTATES', refreshGraceSeconds: 600,
    noRevoke: true, revokeAccepts: 'NONE', revokeBehavior: 'No client-side OAuth revoke endpoint was found; user-side Connected apps revocation is documented.',
    scopeCatalog: Object.freeze([
      scope('read:jira-work', 'READ', 'Read Jira work data.'), scope('write:jira-work', 'WRITE', 'Write Jira work data.'),
      scope('read:jira-user', 'READ', 'Read Jira user data.'), scope('offline_access', 'READ', 'Request a refresh token.'),
    ]),
    errorMappings: Object.freeze([
      { providerCondition: 'invalid_grant or refresh HTTP 403', airiCode: 'reauthorization_required' },
      { providerCondition: 'HTTP 401', airiCode: 'reauthorization_required' },
      { providerCondition: 'HTTP 429 or 503 with Retry-After', airiCode: 'provider_unavailable' },
      { providerCondition: 'HTTP 403 insufficient permission/scope', airiCode: 'scope_insufficient' },
    ]),
    officialDocs: ['https://developer.atlassian.com/cloud/jira/platform/oauth-2-3lo-apps/',
      'https://developer.atlassian.com/cloud/jira/platform/scopes-for-oauth-2-3LO-and-forge-apps/',
      'https://developer.atlassian.com/cloud/jira/platform/rest/v3/intro/',
      'https://developer.atlassian.com/cloud/jira/platform/rest/v3/api-group-myself/',
      'https://developer.atlassian.com/cloud/jira/platform/rate-limiting/'],
  }),
  trello: provider({
    authorizeUrl: 'https://auth.atlassian.com/authorize', tokenUrl: null, refreshUrl: null,
    revokeUrl: null, healthUrl: 'https://api.trello.com/1/members/me', healthMethod: 'GET',
    clientAuth: 'body', tokenClientAuth: 'body', requestFormat: 'json', pkce: true, pkcePolicy: 'REQUIRED_S256',
    rotatesRefreshToken: true, refreshRotationPolicy: 'ROTATES', refreshGraceSeconds: 0, refreshTokenSingleUse: true,
    noRevoke: true, revokeAccepts: 'NONE', revokeBehavior: 'OAuth 2 revoke endpoint is not documented; legacy API-token deletion is a separate flow.',
    scopeCatalog: Object.freeze([
      scope('read:member:trello', 'READ', 'Read the authorized member.'), scope('read:board:trello', 'READ', 'Read authorized boards.'),
      scope('write:board:trello', 'WRITE', 'Write to authorized boards.'), scope('offline_access', 'READ', 'Request a refresh token.'),
      scope('read:enterprise:trello', 'READ', 'Read enterprise resources where authorized.'),
    ]),
    errorMappings: Object.freeze([
      { providerCondition: 'HTTP 401 invalid or missing token', airiCode: 'reauthorization_required' },
      { providerCondition: 'HTTP 403 permission denied', airiCode: 'scope_insufficient' },
      { providerCondition: 'HTTP 429 API_KEY_LIMIT_EXCEEDED or API_TOKEN_LIMIT_EXCEEDED', airiCode: 'provider_unavailable' },
      { providerCondition: 'HTTP 5xx/503', airiCode: 'provider_unavailable' },
    ]),
    tokenEndpointConflict: 'The official docs page overview and direct-call examples list different OAuth 2 token URLs; tokenUrl remains null until resolved.',
    officialDocs: ['https://developer.atlassian.com/cloud/trello/guides/rest-api/oauth-2-confidential-client-usage/',
      'https://developer.atlassian.com/cloud/trello/guides/rest-api/oauth-2-client-configuration/',
      'https://developer.atlassian.com/cloud/trello/guides/rest-api/oauth-2-getting-started/',
      'https://developer.atlassian.com/cloud/trello/guides/rest-api/rate-limits/',
      'https://developer.atlassian.com/cloud/trello/guides/rest-api/status-codes/'],
  }),
  clickup: provider({
    authorizeUrl: 'https://app.clickup.com/api', tokenUrl: 'https://api.clickup.com/api/v2/oauth/token', refreshUrl: null,
    revokeUrl: null, healthUrl: 'https://api.clickup.com/api/v2/user', healthMethod: 'GET', healthRequiredScopes: [],
    clientAuth: 'body', tokenClientAuth: 'body', requestFormat: 'json', pkce: false, pkcePolicy: 'UNVERIFIED',
    noRefresh: true, rotatesRefreshToken: false, refreshRotationPolicy: 'NONE', refreshGraceSeconds: 0,
    noRevoke: true, revokeAccepts: 'NONE', revokeBehavior: 'No app-side revoke endpoint is documented; user revocation appears as token-not-found OAuth error codes.',
    scopeModel: 'WORKSPACE_SELECTION', scopeCatalog: Object.freeze([]),
    errorMappings: Object.freeze([
      { providerCondition: 'OAUTH_019/OAUTH_021/OAUTH_025/OAUTH_077 token not found or authorization revoked', airiCode: 'reauthorization_required' },
      { providerCondition: 'HTTP 429 with X-RateLimit-* headers', airiCode: 'provider_unavailable' },
      { providerCondition: 'workspace not authorized', airiCode: 'scope_insufficient' },
      { providerCondition: 'HTTP 5xx', airiCode: 'provider_unavailable' },
    ]),
    officialDocs: ['https://developer.clickup.com/docs/authentication', 'https://developer.clickup.com/reference/getaccesstoken',
      'https://developer.clickup.com/docs/rate-limits', 'https://developer.clickup.com/docs/common_errors',
      'https://developer.clickup.com/docs/getauthorizeduser'],
  }),
  monday: provider({
    oauthVersion: '2.1', authorizeUrl: 'https://auth.monday.com/oauth2/authorize',
    tokenUrl: 'https://auth.monday.com/oauth_ms/oauth/token', refreshUrl: 'https://auth.monday.com/oauth_ms/oauth/token',
    revokeUrl: 'https://auth.monday.com/oauth_ms/oauth/revoke', healthUrl: 'https://api.monday.com/v2', healthMethod: 'POST',
    healthBody: JSON.stringify({ query: 'query { me { id name } }' }), healthRequiredScopes: ['users:read'],
    clientAuth: 'body', tokenClientAuth: 'body', revokeClientAuth: 'body', requestFormat: 'json', revokeRequestFormat: 'json', pkce: true,
    pkcePolicy: 'REQUIRED_S256', rotatesRefreshToken: true, refreshRotationPolicy: 'ROTATES', refreshGraceSeconds: 0,
    refreshTokenSingleUse: true, revokeAccepts: 'REFRESH_TOKEN',
    revokeBehavior: 'Revoking refresh or omitting token_type_hint revokes the authorization; access-token hint revokes issued access tokens while retaining refresh.',
    scopeCatalog: Object.freeze([
      scope('boards:read', 'READ', 'Read boards.'), scope('boards:write', 'WRITE', 'Write boards.'),
      scope('items:read', 'READ', 'Read items.'), scope('items:write', 'WRITE', 'Write items.'), scope('users:read', 'READ', 'Read users.'),
    ]),
    errorMappings: Object.freeze([
      { providerCondition: 'HTTP 401 authentication failure', airiCode: 'reauthorization_required' },
      { providerCondition: 'HTTP 403 scope or user permission failure', airiCode: 'scope_insufficient' },
      { providerCondition: 'GraphQL errors[] with partial data even when HTTP 200', airiCode: 'provider_request_rejected' },
      { providerCondition: '429 with Retry-After or retry_in_seconds', airiCode: 'provider_unavailable' },
    ]),
    officialDocs: ['https://developer.monday.com/apps/docs/oauth-2-1', 'https://developer.monday.com/apps/docs/oauth-2-0',
      'https://developer.monday.com/apps/docs/oauth', 'https://auth.monday.com/oauth_ms/.well-known/oauth-authorization-server',
      'https://developer.monday.com/api-reference/docs/error-handling', 'https://developer.monday.com/api-reference/docs/rate-limits',
      'https://developer.monday.com/api-reference/docs/authentication'],
  }),
  canva: provider({
    authorizeUrl: 'https://www.canva.com/api/oauth/authorize', tokenUrl: 'https://api.canva.com/rest/v1/oauth/token',
    refreshUrl: 'https://api.canva.com/rest/v1/oauth/token', revokeUrl: 'https://api.canva.com/rest/v1/oauth/revoke',
    healthUrl: 'https://api.canva.com/rest/v1/oauth/introspect', healthMethod: 'POST', healthKind: 'TOKEN_INTROSPECTION',
    clientAuth: 'basic', tokenClientAuth: 'basic', revokeClientAuth: 'basic', requestFormat: 'form', pkce: true,
    pkcePolicy: 'REQUIRED_S256', rotatesRefreshToken: true, refreshRotationPolicy: 'ROTATES', refreshGraceSeconds: 0,
    refreshTokenSingleUse: true, revokeAccepts: 'EITHER',
    revokeBehavior: 'Revoking refresh token revokes its token family and requires new authorization.',
    scopeCatalog: Object.freeze([
      scope('profile:read', 'READ', 'Read user profile.'), scope('design:content:read', 'READ', 'Read design content.'),
      scope('design:content:write', 'WRITE', 'Write design content.'), scope('design:meta:read', 'READ', 'Read design metadata.'),
      scope('folder:read', 'READ', 'Read folders.'), scope('folder:write', 'WRITE', 'Write folders.'),
    ]),
    errorMappings: Object.freeze([
      { providerCondition: 'invalid_access_token or revoked_access_token', airiCode: 'reauthorization_required' },
      { providerCondition: 'invalid_grant', airiCode: 'reauthorization_required' },
      { providerCondition: 'missing_scope or permission_denied', airiCode: 'scope_insufficient' },
      { providerCondition: 'too_many_requests', airiCode: 'provider_unavailable' },
    ]),
    officialDocs: ['https://www.canva.dev/docs/apps/rest-apis/authentication/',
      'https://www.canva.dev/docs/apps/rest-apis/reference/authentication/generate-access-token/',
      'https://www.canva.dev/docs/apps/rest-apis/reference/authentication/introspect-access-token/',
      'https://www.canva.dev/docs/apps/rest-apis/reference/authentication/revoke-token/',
      'https://www.canva.dev/docs/apps/rest-apis/scopes/', 'https://www.canva.dev/docs/apps/rest-apis/error-responses/'],
  }),
});

/** Only these provider response members ever reach the sealed result. */
const RESULT_FIELDS = Object.freeze(['access_token', 'refresh_token', 'token_type', 'expires_in', 'refresh_token_expires_in', 'scope']);

module.exports = { PROVIDERS, RESULT_FIELDS };
