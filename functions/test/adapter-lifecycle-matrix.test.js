'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { PROVIDERS } = require('../broker/providers');
const { fromLegacyProviderSpec } = require('../broker/registry');
const { createConnectionExecution } = require('../broker/connection-execution');

const IDS = Object.keys(PROVIDERS);
const callback = { authorizationCode: 'local-code', redirectUri: 'https://airi.invalid/callback', codeVerifier: 'v'.repeat(64) };
const record = (id, mode = 'DEVICE_HPKE') => ({ tokenStorageMode: mode, providerId: id,
  subjectUid: 'local-user', serverProjectId: 'local-project', connectionId: `local-${id}`, keyHash: 'local-key' });
const jsonResponse = (status, value) => ({ ok: status >= 200 && status < 300, status,
  text: async () => JSON.stringify(value), json: async () => value });

function harness(id, behavior = {}) {
  const spec = PROVIDERS[id];
  const provider = fromLegacyProviderSpec(id, spec);
  const calls = [];
  let stored = Buffer.from('local-refresh');
  const vault = {
    get: async () => Buffer.from(stored),
    put: async (_record, value) => { stored = Buffer.from(value); },
    clear: async () => { stored = null; },
  };
  const fetchImpl = async (url, init) => {
    calls.push({ url, init });
    if (typeof url !== 'string') throw new Error('missing provider endpoint');
    if (behavior.fetch) return behavior.fetch({ url, init, calls, provider });
    if (url === provider.tokenEndpoint || url === provider.refreshEndpoint) {
      return jsonResponse(200, { access_token: 'local-access', refresh_token: 'local-next-refresh', expires_in: 300 });
    }
    if (url === provider.revocationEndpoint) return jsonResponse(200, {});
    return jsonResponse(200, provider.health.kind === 'TOKEN_INTROSPECTION' ? { active: true } : { data: { me: { id: 'local' } } });
  };
  return { provider, calls, vault, execution: createConnectionExecution({ fetchImpl, vault,
    getClientId: () => 'local-client-id', getClientSecret: () => 'local-client-secret' }), getStored: () => stored };
}

test(`registry matrix enumerates every provider ID (${IDS.length})`, () => {
  assert.deepEqual(IDS, Object.keys(PROVIDERS));
  for (const id of IDS) {
    const provider = fromLegacyProviderSpec(id, PROVIDERS[id]);
    assert.equal(provider.providerId, id);
    assert.ok(provider.tokenPolicy && provider.health, `${id} has runtime token and health policy`);
  }
});

test('exchange matrix proves real local token exchange or explicitly unsupported fail-closed behavior', async (t) => {
  for (const id of IDS) await t.test(id, async () => {
    const f = harness(id);
    if (!f.provider.tokenEndpoint) {
      await assert.rejects(f.execution.exchange({ provider: f.provider, callback: { ...callback, codeVerifier: 'v'.repeat(64) } }), /provider_not_configured/);
      assert.equal(f.calls.length, 0, 'missing endpoint is rejected before transport');
      assert.equal(PROVIDERS[id].tokenEndpointConflict !== undefined, true, 'unsupported status is explicit');
      return;
    }
    const exchangeCallback = ['REQUIRED_S256', 'OPTIONAL_S256'].includes(f.provider.pkce) ? callback : { ...callback, codeVerifier: undefined };
    const result = await f.execution.exchange({ provider: f.provider, callback: exchangeCallback });
    assert.equal(result.credential, 'local-next-refresh');
    assert.equal(f.calls.length, 1);
    assert.equal(f.calls[0].url, f.provider.tokenEndpoint);
    assert.equal(f.calls[0].init.method, 'POST');
  });
});

test('refresh/rotation matrix performs refresh or returns explicit unsupported without transport', async (t) => {
  for (const id of IDS) await t.test(id, async () => {
    const f = harness(id);
    const result = await f.execution.refresh({ provider: f.provider, record: record(id, 'SERVER_VAULT') });
    if (f.provider.tokenPolicy.refresh === 'NONE') {
      assert.equal(result.ok, false);
      assert.equal(result.code, 'refresh_unsupported');
      assert.equal(f.calls.length, 0);
      return;
    }
    if (!f.provider.refreshEndpoint && !f.provider.tokenEndpoint) {
      assert.equal(result.ok, false);
      assert.equal(result.code, 'provider_not_configured');
      assert.equal(f.calls.length, 0, 'missing refresh endpoint is rejected before transport');
      return;
    }
    assert.equal(result.ok, true);
    assert.equal(result.accessToken, 'local-access');
    assert.equal(f.calls.length, 1);
    assert.equal(f.calls[0].url, f.provider.refreshEndpoint || f.provider.tokenEndpoint);
    if (f.provider.tokenPolicy.refreshRotationPolicy === 'ROTATES') assert.equal(result.refreshToken, 'local-next-refresh');
  });
});

test('ambiguous crash-after-provider response never reuses a rotating server-vault credential', async (t) => {
  for (const id of IDS) await t.test(id, async () => {
    const f = harness(id, { fetch: async () => { throw new Error('simulated lost response after provider processed request'); } });
    const result = await f.execution.refresh({ provider: f.provider, record: record(id, 'SERVER_VAULT') });
    if (f.provider.tokenPolicy.refresh === 'NONE') {
      assert.equal(result.code, 'refresh_unsupported');
      return;
    }
    if (!f.provider.refreshEndpoint && !f.provider.tokenEndpoint) {
      assert.equal(result.ok, false, 'missing endpoint cannot succeed');
      assert.equal(result.code, 'provider_not_configured');
      assert.equal(f.calls.length, 0, 'missing endpoint is rejected before transport');
      return;
    }
    assert.equal(result.ok, false);
    if (f.provider.tokenPolicy.refreshRotationPolicy === 'ROTATES') {
      assert.equal(result.code, 'refresh_rotation_outcome_unknown');
      assert.equal(result.reauthRequired, true);
      assert.equal(f.getStored(), null, 'ambiguous one-time refresh credential was cleared');
    } else {
      assert.equal(result.code, 'provider_unavailable');
      assert.equal(f.getStored().toString(), 'local-refresh');
    }
  });
});

test('invalid_grant and revoked/expired health responses require reauthorization', async (t) => {
  for (const id of IDS) await t.test(`${id} invalid_grant`, async () => {
    const f = harness(id, { fetch: async () => jsonResponse(400, { error: 'invalid_grant' }) });
    const result = await f.execution.refresh({ provider: f.provider, record: record(id, 'SERVER_VAULT') });
    if (f.provider.tokenPolicy.refresh === 'NONE') {
      assert.equal(result.code, 'refresh_unsupported');
      return;
    }
    if (!f.provider.refreshEndpoint && !f.provider.tokenEndpoint) {
      assert.equal(result.ok, false, 'missing endpoint cannot succeed');
      assert.equal(result.code, 'provider_not_configured');
      assert.equal(f.calls.length, 0, 'missing endpoint is rejected before transport');
      return;
    }
    assert.equal(result.code, 'invalid_grant');
    assert.equal(result.reauthRequired, true);
    assert.equal(f.getStored(), null);
  });
  for (const id of IDS) await t.test(`${id} expired or revoked`, async () => {
    const f = harness(id, { fetch: async ({ url, provider }) => {
      if (url === provider.tokenEndpoint || url === provider.refreshEndpoint) return jsonResponse(200, { access_token: 'local-access', refresh_token: 'local-next' });
      return jsonResponse(401, { error: 'invalid_token' });
    } });
    const result = await f.execution.health({ provider: f.provider, record: record(id, 'SERVER_VAULT') });
    if (f.provider.tokenPolicy.refresh === 'NONE') {
      assert.equal(result.status, 'FAILED');
      assert.equal(f.calls.length, 0, 'refresh unsupported: health probe is not attempted');
    } else if (!f.provider.refreshEndpoint && !f.provider.tokenEndpoint) {
      assert.equal(result.status, 'FAILED');
      assert.equal(result.safeCode, 'provider_not_configured');
      assert.equal(f.calls.length, 0, 'unresolved provider endpoint fails before transport');
    } else {
      assert.equal(result.status, 'FAILED');
      assert.equal(result.revoked, true);
      assert.equal(result.safeCode, 'reauth_required');
    }
  });
});

test('health outage and wrong-scope response are classified from transport outcomes', async (t) => {
  for (const id of IDS) await t.test(`${id} outage`, async () => {
    const f = harness(id, { fetch: async ({ url, provider }) => {
      if (url === provider.tokenEndpoint || url === provider.refreshEndpoint) return jsonResponse(200, { access_token: 'local-access', refresh_token: 'local-next' });
      return jsonResponse(503, {});
    } });
    const result = await f.execution.health({ provider: f.provider, record: record(id, 'SERVER_VAULT') });
    if (f.provider.tokenPolicy.refresh === 'NONE' || (!f.provider.refreshEndpoint && !f.provider.tokenEndpoint)) assert.equal(result.status, 'FAILED');
    else { assert.equal(result.status, 'FAILED'); assert.equal(result.safeCode, 'provider_unavailable'); }
  });
  for (const id of IDS) await t.test(`${id} scope denial`, async () => {
    const f = harness(id, { fetch: async ({ url, provider }) => {
      if (url === provider.tokenEndpoint || url === provider.refreshEndpoint) return jsonResponse(200, { access_token: 'local-access', refresh_token: 'local-next' });
      if (id === 'monday') return jsonResponse(200, { errors: [{ message: 'denied', extensions: { code: 'FORBIDDEN', status_code: 403 } }] });
      return jsonResponse(403, {});
    } });
    const result = await f.execution.health({ provider: f.provider, record: record(id, 'SERVER_VAULT') });
    if (f.provider.tokenPolicy.refresh === 'NONE' || (!f.provider.refreshEndpoint && !f.provider.tokenEndpoint)) assert.equal(result.status, 'FAILED');
    else { assert.equal(result.status, 'DEGRADED'); assert.equal(result.safeCode, 'scope_insufficient'); }
  });
});

test('revoke matrix distinguishes provider revoke pass from unsupported/unsafe skipped', async (t) => {
  for (const id of IDS) await t.test(id, async () => {
    const f = harness(id);
    const result = await f.execution.revoke({ provider: f.provider, record: record(id, 'SERVER_VAULT') });
    if (!f.provider.revoke.supported || !f.provider.revocationEndpoint || f.provider.revoke.accepts === 'ACCESS_TOKEN') {
      assert.notEqual(result.ok, true, 'unsupported or unsafe token-type contract is not reported as pass');
      assert.equal(f.calls.length, 0);
      if (!f.provider.revoke.supported) assert.equal(result.skipped, true);
      return;
    }
    assert.equal(result.ok, true);
    assert.equal(f.calls.length, 1);
    assert.equal(f.calls[0].url, f.provider.revocationEndpoint);
  });
});

test('Figma refresh uses its documented refresh endpoint rather than the token endpoint', async () => {
  const f = harness('figma');
  const result = await f.execution.refresh({ provider: f.provider, record: record('figma', 'SERVER_VAULT') });
  assert.equal(result.ok, true);
  assert.equal(f.calls.length, 1);
  assert.equal(f.calls[0].url, 'https://api.figma.com/v1/oauth/refresh');
  assert.notEqual(f.calls[0].url, f.provider.tokenEndpoint);
});

test('Trello unresolved OAuth endpoint fails closed for exchange and refresh before transport', async () => {
  const f = harness('trello');
  assert.equal(f.provider.tokenEndpoint, undefined);
  assert.equal(f.provider.refreshEndpoint, undefined);
  await assert.rejects(f.execution.exchange({ provider: f.provider, callback }), /provider_not_configured/);
  const result = await f.execution.refresh({ provider: f.provider, record: record('trello', 'SERVER_VAULT') });
  assert.equal(result.code, 'provider_not_configured');
  assert.equal(f.calls.length, 0);
});
