'use strict';
/**
 * Providers as DATA (plan §2, strategy D). Release state is enforced both here and in CI:
 * BROKER_ENABLED_PROVIDERS is a request, never an authorization to enable an unverified entry.
 * Box's OAuth endpoints, scope names, token lifecycle and revoke semantics were checked against
 * official Box documentation on 2026-12-02. All other entries remain unverified and release-blocked.
 */
const BLOCKED_RELEASE = Object.freeze({
  docsChecked: false,
  evidenceStatus: 'UNVERIFIED',
  releaseStatus: 'BLOCKED',
  enabledInRelease: false,
});

function blockedProvider(spec) {
  return Object.freeze({ ...spec, ...BLOCKED_RELEASE });
}

const PROVIDERS = Object.freeze({
  box: Object.freeze({
    authorizeUrl: 'https://account.box.com/api/oauth2/authorize',
    tokenUrl: 'https://api.box.com/oauth2/token',
    refreshUrl: 'https://api.box.com/oauth2/token',
    revokeUrl: 'https://api.box.com/oauth2/revoke',
    healthUrl: 'https://api.box.com/2.0/users/me',
    clientAuth: 'body', requestFormat: 'form', pkce: false,
    rotatesRefreshToken: true, refreshGraceSeconds: 0,
    accessTokenLifetimeSeconds: 3600,
    refreshTokenLifetimeSeconds: 60 * 24 * 60 * 60,
    refreshTokenSingleUse: true,
    revokeAccepts: 'ACCESS_TOKEN',
    officialDocs: Object.freeze([
      'https://developer.box.com/guides/authentication/oauth2',
      'https://developer.box.com/reference/get-authorize',
      'https://developer.box.com/reference/post-oauth2-token',
      'https://developer.box.com/reference/post-oauth2-token--refresh',
      'https://developer.box.com/reference/post-oauth2-revoke',
      'https://developer.box.com/guides/authentication/tokens/refresh/',
      'https://developer.box.com/guides/api-calls/permissions-and-errors/expiration',
      'https://developer.box.com/guides/api-calls/permissions-and-errors/scopes',
      'https://developer.box.com/reference/get-users-me',
    ]),
    docsChecked: true,
    evidenceStatus: 'DOCS_VERIFIED',
    releaseStatus: 'BLOCKED',
    enabledInRelease: false,
  }),
  asana: blockedProvider({
    tokenUrl: 'https://app.asana.com/-/oauth_token',
    revokeUrl: 'https://app.asana.com/-/oauth_revoke',
    clientAuth: 'body', requestFormat: 'form', pkce: true,
    rotatesRefreshToken: false, refreshGraceSeconds: 0,
  }),
  todoist: blockedProvider({
    tokenUrl: 'https://todoist.com/oauth/access_token',
    revokeUrl: null,
    clientAuth: 'body', requestFormat: 'form', pkce: false,
    rotatesRefreshToken: true, refreshGraceSeconds: 60,
  }),
  figma: blockedProvider({
    tokenUrl: 'https://api.figma.com/v1/oauth/token',
    refreshUrl: 'https://api.figma.com/v1/oauth/refresh',
    revokeUrl: null,
    clientAuth: 'basic', requestFormat: 'form', pkce: true,
    rotatesRefreshToken: false, refreshGraceSeconds: 0,
  }),
  jira: blockedProvider({
    tokenUrl: 'https://auth.atlassian.com/oauth/token',
    revokeUrl: null,
    clientAuth: 'body', requestFormat: 'json', pkce: false,
    rotatesRefreshToken: true, refreshGraceSeconds: 600,
  }),
  trello: blockedProvider({
    tokenUrl: null, // OAuth 2.0 endpoints are not verified: provider cannot be enabled yet.
    revokeUrl: null,
    clientAuth: 'body', requestFormat: 'form', pkce: true,
    rotatesRefreshToken: true, refreshGraceSeconds: 0,
  }),
  clickup: blockedProvider({
    tokenUrl: 'https://api.clickup.com/api/v2/oauth/token',
    revokeUrl: null,
    clientAuth: 'body', requestFormat: 'json', pkce: false,
    rotatesRefreshToken: false, refreshGraceSeconds: 0, // no refresh tokens documented in the existing record
    noRefresh: true,
  }),
  monday: blockedProvider({
    tokenUrl: 'https://auth.monday.com/oauth2/token',
    revokeUrl: null,
    clientAuth: 'body', requestFormat: 'json', pkce: true,
    rotatesRefreshToken: true, refreshGraceSeconds: 0,
  }),
  canva: blockedProvider({
    tokenUrl: 'https://api.canva.com/rest/v1/oauth/token',
    revokeUrl: 'https://api.canva.com/rest/v1/oauth/revoke',
    clientAuth: 'basic', requestFormat: 'form', pkce: true,
    rotatesRefreshToken: true, refreshGraceSeconds: 0,
  }),
});

/** Only these provider response members ever reach the sealed result. */
const RESULT_FIELDS = Object.freeze(['access_token', 'refresh_token', 'token_type', 'expires_in', 'refresh_token_expires_in', 'scope']);

module.exports = { PROVIDERS, RESULT_FIELDS };
