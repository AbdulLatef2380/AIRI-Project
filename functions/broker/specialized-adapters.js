'use strict';

/**
 * Provider-specific OAuth policy for the M3 adapters.
 *
 * This module is deliberately pure: it builds requests and maps documented provider
 * responses, but never reads secrets, performs network I/O, or enables a provider. Release
 * activation remains owned by provider_evidence_gate.js and requires credentialed device proof.
 */

const ADAPTERS = Object.freeze({
  google: Object.freeze({
    providerId: 'google',
    providerName: 'Google',
    authorizationEndpoint: 'https://accounts.google.com/o/oauth2/v2/auth',
    tokenEndpoint: 'https://oauth2.googleapis.com/token',
    revocationEndpoint: 'https://oauth2.googleapis.com/revoke',
    healthEndpoint: 'https://openidconnect.googleapis.com/v1/userinfo',
    defaultScopes: Object.freeze(['openid', 'email', 'profile']),
    authorizationDefaults: Object.freeze({ access_type: 'offline', include_granted_scopes: 'true', response_type: 'code' }),
    clientAuthentication: 'BODY',
    pkce: 'OPTIONAL_S256',
    docs: Object.freeze(['https://developers.google.com/identity/protocols/oauth2/web-server']),
  }),
  microsoft: Object.freeze({
    providerId: 'microsoft',
    providerName: 'Microsoft',
    authorizationEndpoint: 'https://login.microsoftonline.com/common/oauth2/v2.0/authorize',
    tokenEndpoint: 'https://login.microsoftonline.com/common/oauth2/v2.0/token',
    revocationEndpoint: null,
    healthEndpoint: 'https://graph.microsoft.com/v1.0/me',
    defaultScopes: Object.freeze(['openid', 'profile', 'email', 'offline_access']),
    authorizationDefaults: Object.freeze({ response_type: 'code', response_mode: 'query' }),
    clientAuthentication: 'BODY',
    pkce: 'REQUIRED_S256',
    docs: Object.freeze(['https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-auth-code-flow']),
  }),
  github: Object.freeze({
    providerId: 'github',
    providerName: 'GitHub',
    authorizationEndpoint: 'https://github.com/login/oauth/authorize',
    tokenEndpoint: 'https://github.com/login/oauth/access_token',
    revocationEndpoint: null,
    healthEndpoint: 'https://api.github.com/user',
    defaultScopes: Object.freeze(['read:user', 'user:email']),
    authorizationDefaults: Object.freeze({}),
    clientAuthentication: 'BODY',
    pkce: 'REQUIRED_S256',
    docs: Object.freeze(['https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps']),
  }),
});

const PKCE = /^[A-Za-z0-9._~-]{43,128}$/;

function getAdapter(providerId) {
  const adapter = ADAPTERS[providerId];
  if (!adapter) throw new Error('provider_not_registered');
  return adapter;
}

function buildAuthorizationRequest(providerId, input = {}) {
  const adapter = getAdapter(providerId);
  if (typeof input.clientId !== 'string' || !input.clientId.trim()) throw new Error('invalid_client_id');
  if (typeof input.redirectUri !== 'string' || !/^https:\/\//.test(input.redirectUri)) throw new Error('invalid_redirect_uri');
  if (typeof input.state !== 'string' || input.state.length < 16 || input.state.length > 512) throw new Error('invalid_state');
  const scopes = Array.isArray(input.scopes) && input.scopes.length ? input.scopes : adapter.defaultScopes;
  if (!scopes.every((scope) => typeof scope === 'string' && scope.trim())) throw new Error('invalid_scopes');
  const params = new URLSearchParams({
    ...adapter.authorizationDefaults,
    client_id: input.clientId,
    redirect_uri: input.redirectUri,
    scope: scopes.join(' '),
    state: input.state,
  });
  if (adapter.pkce === 'REQUIRED_S256' || input.codeChallenge !== undefined) {
    if (typeof input.codeChallenge !== 'string' || !/^[A-Za-z0-9_-]{43}$/.test(input.codeChallenge)) throw new Error('invalid_code_challenge');
    params.set('code_challenge', input.codeChallenge);
    params.set('code_challenge_method', 'S256');
  }
  return `${adapter.authorizationEndpoint}?${params.toString()}`;
}

function buildTokenRequest(providerId, input = {}) {
  const adapter = getAdapter(providerId);
  if (typeof input.code !== 'string' || !input.code || typeof input.redirectUri !== 'string') throw new Error('invalid_authorization_code');
  const body = new URLSearchParams({
    client_id: input.clientId || '',
    code: input.code,
    redirect_uri: input.redirectUri,
    grant_type: 'authorization_code',
  });
  if (adapter.pkce !== 'UNSUPPORTED') {
    if (typeof input.codeVerifier !== 'string' || !PKCE.test(input.codeVerifier)) throw new Error('invalid_code_verifier');
    body.set('code_verifier', input.codeVerifier);
  }
  return { url: adapter.tokenEndpoint, body };
}

function buildRefreshRequest(providerId, refreshToken) {
  const adapter = getAdapter(providerId);
  if (typeof refreshToken !== 'string' || !refreshToken) throw new Error('invalid_refresh_token');
  return {
    url: adapter.tokenEndpoint,
    body: new URLSearchParams({ client_id: '', grant_type: 'refresh_token', refresh_token: refreshToken }),
  };
}

function mapProviderError(providerId, input = {}) {
  getAdapter(providerId);
  const status = Number(input.status);
  const error = typeof input.error === 'string' ? input.error : '';
  if (error === 'invalid_grant' || error === 'invalid_token' || status === 401) return { code: 'reauthorization_required', retryable: false };
  if (error === 'insufficient_scope' || status === 403) return { code: 'scope_insufficient', retryable: false };
  if (error === 'invalid_client' || error === 'unauthorized_client') return { code: 'provider_rejected_client', retryable: false };
  if (status === 408 || status === 429 || status >= 500) return { code: 'provider_unavailable', retryable: true };
  return { code: 'provider_request_rejected', retryable: false };
}

module.exports = { ADAPTERS, buildAuthorizationRequest, buildTokenRequest, buildRefreshRequest, mapProviderError };
