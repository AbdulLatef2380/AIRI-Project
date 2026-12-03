'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { PROVIDERS } = require('../broker/providers');
const { fromLegacyProviderSpec } = require('../broker/registry');
const { createConnectionExecution } = require('../broker/connection-execution');

const verifier = 'v'.repeat(64);
const baseCallback = { authorizationCode: 'test-authorization-code', redirectUri: 'https://airi.example.test/oauth/callback' };
function make(providerId, response = { access_token: 'test-access', refresh_token: 'test-refresh', expires_in: 3600 }, vault = null) {
  const provider = fromLegacyProviderSpec(providerId, PROVIDERS[providerId]);
  const calls = [];
  const execution = createConnectionExecution({
    getClientId: () => 'local-client-id',
    getClientSecret: () => 'local-client-secret',
    vault,
    fetchImpl: async (url, init) => {
      calls.push({ url, init });
      return { ok: true, status: 200, text: async () => JSON.stringify(response) };
    },
  });
  return { provider, calls, execution };
}

test('provider box local conformance: token exchange is form encoded with body client authentication', async () => {
  const f = make('box');
  const result = await f.execution.exchange({ provider: f.provider, callback: baseCallback });
  assert.equal(result.credential, 'test-refresh');
  assert.equal(f.calls[0].url, PROVIDERS.box.tokenUrl);
  assert.equal(f.calls[0].init.headers['Content-Type'], 'application/x-www-form-urlencoded');
  const body = new URLSearchParams(f.calls[0].init.body);
  assert.equal(body.get('client_id'), 'local-client-id');
  assert.equal(body.get('client_secret'), 'local-client-secret');
});

test('provider asana local conformance: form exchange carries optional S256 verifier', async () => {
  const f = make('asana');
  await f.execution.exchange({ provider: f.provider, callback: { ...baseCallback, codeVerifier: verifier } });
  assert.equal(f.calls[0].url, PROVIDERS.asana.tokenUrl);
  assert.equal(f.calls[0].init.headers['Content-Type'], 'application/x-www-form-urlencoded');
  assert.equal(new URLSearchParams(f.calls[0].init.body).get('code_verifier'), verifier);
});

test('provider todoist local conformance: form auth and omitted refresh token preserve the existing credential', async () => {
  const f = make('todoist', { access_token: 'new-access', expires_in: 3600 });
  const result = await f.execution.refresh({
    provider: f.provider,
    record: { tokenStorageMode: 'DEVICE_HPKE', keyHash: 'local-key' },
    context: { credential: 'old-refresh-token' },
  });
  assert.equal(result.ok, true);
  assert.equal(f.calls[0].url, PROVIDERS.todoist.refreshUrl);
  assert.equal(f.calls[0].init.headers['Content-Type'], 'application/x-www-form-urlencoded');
  const body = new URLSearchParams(f.calls[0].init.body);
  assert.equal(body.get('refresh_token'), 'old-refresh-token');
  assert.equal(result.refreshToken, 'old-refresh-token');
});

test('provider figma local conformance: Basic authentication and form encoding are used', async () => {
  const f = make('figma');
  await f.execution.exchange({ provider: f.provider, callback: { ...baseCallback, codeVerifier: verifier } });
  assert.match(f.calls[0].init.headers.Authorization, /^Basic /);
  assert.equal(f.calls[0].init.headers['Content-Type'], 'application/x-www-form-urlencoded');
  assert.equal(String(f.calls[0].init.body).includes('client_secret='), false);
  assert.equal(new URLSearchParams(f.calls[0].init.body).get('code_verifier'), verifier);
});

test('provider jira local conformance: JSON body and no unverified PKCE assumption', async () => {
  const f = make('jira');
  await f.execution.exchange({ provider: f.provider, callback: baseCallback });
  assert.equal(f.calls[0].url, PROVIDERS.jira.tokenUrl);
  assert.equal(f.calls[0].init.headers['Content-Type'], 'application/json');
  const body = JSON.parse(f.calls[0].init.body);
  assert.equal(body.client_secret, 'local-client-secret');
  assert.equal(Object.hasOwn(body, 'code_verifier'), false);
});

test('provider trello local conformance: conflicted token endpoint remains unset and cannot issue a request', async () => {
  const f = make('trello');
  assert.equal(PROVIDERS.trello.tokenUrl, null);
  assert.equal(f.provider.tokenEndpoint, undefined);
  assert.equal(f.provider.enabledInRelease, false);
  assert.equal(PROVIDERS.trello.tokenEndpointConflict.includes('different OAuth 2 token URLs'), true);
  assert.equal(f.calls.length, 0);
});

test('provider clickup local conformance: JSON token exchange and workspace selection without invented scopes', async () => {
  const f = make('clickup');
  await f.execution.exchange({ provider: f.provider, callback: baseCallback });
  assert.equal(f.calls[0].url, PROVIDERS.clickup.tokenUrl);
  assert.equal(f.calls[0].init.headers['Content-Type'], 'application/json');
  assert.deepEqual(f.provider.scopeCatalog, []);
  assert.equal(f.provider.scopeModel, 'WORKSPACE_SELECTION');
  const noRefresh = await f.execution.refresh({ provider: f.provider, record: { tokenStorageMode: 'DEVICE_HPKE' }, context: { credential: 'unused' } });
  assert.equal(noRefresh.code, 'refresh_unsupported');
  assert.equal(f.calls.length, 1, 'unsupported refresh never reaches the provider');
});

test('provider monday local conformance: OAuth 2.1 requires PKCE and uses JSON for token exchange and revoke', async () => {
  const f = make('monday', undefined, { get: async () => Buffer.from('test-refresh-token') });
  await f.execution.exchange({ provider: f.provider, callback: { ...baseCallback, codeVerifier: verifier } });
  assert.equal(f.calls[0].url, PROVIDERS.monday.tokenUrl);
  assert.equal(f.calls[0].init.headers['Content-Type'], 'application/json');
  assert.equal(JSON.parse(f.calls[0].init.body).code_verifier, verifier);

  const revoke = await f.execution.revoke({
    provider: f.provider,
    record: { tokenStorageMode: 'SERVER_VAULT', subjectUid: 'u', serverProjectId: 'p', providerId: 'monday', connectionId: 'c' },
  });
  assert.equal(revoke.ok, true);
  assert.equal(f.calls[1].url, PROVIDERS.monday.revokeUrl);
  assert.equal(f.calls[1].init.headers['Content-Type'], 'application/json');
  assert.equal(JSON.parse(f.calls[1].init.body).token, 'test-refresh-token');
});

test('provider canva local conformance: PKCE S256, form encoding, and Basic client authentication', async () => {
  const f = make('canva');
  await f.execution.exchange({ provider: f.provider, callback: { ...baseCallback, codeVerifier: verifier } });
  assert.equal(f.calls[0].url, PROVIDERS.canva.tokenUrl);
  assert.match(f.calls[0].init.headers.Authorization, /^Basic /);
  assert.equal(f.calls[0].init.headers['Content-Type'], 'application/x-www-form-urlencoded');
  assert.equal(new URLSearchParams(f.calls[0].init.body).get('code_verifier'), verifier);
  assert.equal(String(f.calls[0].init.body).includes('client_secret='), false);
});
