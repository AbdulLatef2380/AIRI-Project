'use strict';
/**
 * Providers as DATA (plan §2, strategy D). Adding a provider = one entry here plus its secret and
 * client id in configuration; there is no provider-specific control flow in core.js.
 *
 * IMPORTANT: every endpoint below comes from the developer's knowledge of each provider's
 * documentation, NOT from a page opened in the session that wrote this file (no network).
 * `docsChecked: false` means the entry must be compared with the provider's current OAuth page
 * before the provider is listed in BROKER_ENABLED_PROVIDERS. Nothing is served for a provider
 * that is not explicitly enabled. Zapier is deliberately absent (blocked by release policy).
 */
const PROVIDERS = Object.freeze({
  box: {
    tokenUrl: 'https://api.box.com/oauth2/token',
    revokeUrl: 'https://api.box.com/oauth2/revoke',
    clientAuth: 'body', requestFormat: 'form', pkce: false,
    rotatesRefreshToken: true, refreshGraceSeconds: 0,
    docsChecked: false,
  },
  asana: {
    tokenUrl: 'https://app.asana.com/-/oauth_token',
    revokeUrl: 'https://app.asana.com/-/oauth_revoke',
    clientAuth: 'body', requestFormat: 'form', pkce: true,
    rotatesRefreshToken: false, refreshGraceSeconds: 0,
    docsChecked: false,
  },
  todoist: {
    tokenUrl: 'https://todoist.com/oauth/access_token',
    revokeUrl: null,
    clientAuth: 'body', requestFormat: 'form', pkce: false,
    rotatesRefreshToken: true, refreshGraceSeconds: 60,
    docsChecked: false,
  },
  figma: {
    tokenUrl: 'https://api.figma.com/v1/oauth/token',
    refreshUrl: 'https://api.figma.com/v1/oauth/refresh',
    revokeUrl: null,
    clientAuth: 'basic', requestFormat: 'form', pkce: true,
    rotatesRefreshToken: false, refreshGraceSeconds: 0,
    docsChecked: false,
  },
  jira: {
    tokenUrl: 'https://auth.atlassian.com/oauth/token',
    revokeUrl: null,
    clientAuth: 'body', requestFormat: 'json', pkce: false,
    rotatesRefreshToken: true, refreshGraceSeconds: 600,
    docsChecked: false,
  },
  trello: {
    tokenUrl: null, // new OAuth 2.0 endpoints not known to the author: provider cannot be enabled yet
    revokeUrl: null,
    clientAuth: 'body', requestFormat: 'form', pkce: true,
    rotatesRefreshToken: true, refreshGraceSeconds: 0,
    docsChecked: false,
  },
  clickup: {
    tokenUrl: 'https://api.clickup.com/api/v2/oauth/token',
    revokeUrl: null,
    clientAuth: 'body', requestFormat: 'json', pkce: false,
    rotatesRefreshToken: false, refreshGraceSeconds: 0, // no refresh tokens documented
    noRefresh: true,
    docsChecked: false,
  },
  monday: {
    tokenUrl: 'https://auth.monday.com/oauth2/token',
    revokeUrl: null,
    clientAuth: 'body', requestFormat: 'json', pkce: true,
    rotatesRefreshToken: true, refreshGraceSeconds: 0,
    docsChecked: false,
  },
  canva: {
    tokenUrl: 'https://api.canva.com/rest/v1/oauth/token',
    revokeUrl: 'https://api.canva.com/rest/v1/oauth/revoke',
    clientAuth: 'basic', requestFormat: 'form', pkce: true,
    rotatesRefreshToken: true, refreshGraceSeconds: 0,
    docsChecked: false,
  },
});

/** Only these provider response members ever reach the sealed result. */
const RESULT_FIELDS = Object.freeze(['access_token', 'refresh_token', 'token_type', 'expires_in', 'refresh_token_expires_in', 'scope']);

module.exports = { PROVIDERS, RESULT_FIELDS };
