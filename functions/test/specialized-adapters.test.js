'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const {
  ADAPTERS,
  buildAuthorizationRequest,
  buildTokenRequest,
  buildRefreshRequest,
  mapProviderError,
} = require('../broker/specialized-adapters');

const challenge = 'A'.repeat(43);
const verifier = 'v'.repeat(43);

for (const providerId of Object.keys(ADAPTERS)) {
  test(`${providerId} builds a state-bound authorization request`, () => {
    const url = new URL(buildAuthorizationRequest(providerId, {
      clientId: 'client-id',
      redirectUri: 'https://airi.example/oauth/callback',
      state: 'state-value-123456',
      scopes: ['read:user'],
      codeChallenge: challenge,
    }));
    assert.equal(url.searchParams.get('client_id'), 'client-id');
    assert.equal(url.searchParams.get('state'), 'state-value-123456');
    assert.equal(url.searchParams.get('redirect_uri'), 'https://airi.example/oauth/callback');
    assert.equal(url.searchParams.get('code_challenge_method'), 'S256');
  });

  test(`${providerId} requires PKCE verifier at token exchange`, () => {
    const request = buildTokenRequest(providerId, {
      clientId: 'client-id', code: 'temporary-code',
      redirectUri: 'https://airi.example/oauth/callback', codeVerifier: verifier,
    });
    assert.equal(request.body.get('grant_type'), 'authorization_code');
    assert.equal(request.body.get('code_verifier'), verifier);
    assert.throws(() => buildTokenRequest(providerId, {
      clientId: 'client-id', code: 'temporary-code', redirectUri: 'https://airi.example/oauth/callback',
    }), /invalid_code_verifier/);
  });

  test(`${providerId} builds refresh request without exposing token in URL`, () => {
    const request = buildRefreshRequest(providerId, 'refresh-secret');
    assert.equal(new URL(request.url).search, '');
    assert.equal(request.body.get('refresh_token'), 'refresh-secret');
  });
}

test('provider errors map to stable AIRI codes', () => {
  assert.deepEqual(mapProviderError('google', { error: 'invalid_grant' }), { code: 'reauthorization_required', retryable: false });
  assert.deepEqual(mapProviderError('microsoft', { status: 429 }), { code: 'provider_unavailable', retryable: true });
  assert.deepEqual(mapProviderError('github', { status: 403 }), { code: 'scope_insufficient', retryable: false });
});

test('authorization requests reject unsafe redirect and missing state', () => {
  assert.throws(() => buildAuthorizationRequest('google', {
    clientId: 'client-id', redirectUri: 'http://localhost/callback', state: 'state-value-123456', codeChallenge: challenge,
  }), /invalid_redirect_uri/);
  assert.throws(() => buildAuthorizationRequest('github', {
    clientId: 'client-id', redirectUri: 'https://airi.example/callback', state: 'short', codeChallenge: challenge,
  }), /invalid_state/);
});
