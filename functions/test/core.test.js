'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const hpke = require('../broker/hpke');
const { sealInfo } = require('../broker/canonical');
const { createBroker } = require('../broker/core');
const { createStore, memoryKv } = require('../broker/store');
const { PROVIDERS } = require('../broker/providers');
const TEST_PROVIDERS = Object.fromEntries(Object.entries(PROVIDERS).map(([id, spec]) => [id, {
  ...spec, docsChecked: true, evidenceStatus: 'DEVICE_VERIFIED', releaseStatus: 'READY', enabledInRelease: true,
}]));

const REDIRECT = 'https://airi.example.web.app/oauth/callback';
const SECRET = 'CLIENT-SECRET-VALUE';
const CODE = 'AUTH-CODE-12345';
const OLD_RT = 'OLD-REFRESH-TOKEN';
const NEW_AT = 'NEW-ACCESS-TOKEN';
const NEW_RT = 'NEW-REFRESH-TOKEN';
const uuid = () => crypto.randomUUID();

function setup({ enabled = ['box'], handler, clock, providers = TEST_PROVIDERS } = {}) {
  const calls = [];
  const logs = [];
  let t = 1_000_000;
  const now = clock || (() => t);
  const kv = memoryKv();
  const fetchImpl = async (url, init) => {
    calls.push({ url, init });
    return handler ? handler(url, init, calls.length) : ok({ access_token: NEW_AT, refresh_token: NEW_RT, expires_in: 3600, scope: 'root_readonly', token_type: 'bearer' });
  };
  const broker = createBroker({
    providers, enabledProviders: enabled,
    getClientId: () => 'public-client-id', getSecret: () => SECRET,
    allowedRedirects: () => [REDIRECT], store: createStore(kv, { now }), fetchImpl, now, log: (e) => logs.push(e),
  });
  return { broker, calls, logs, kv, advance: (ms) => { t += ms; } };
}
const ok = (obj, status = 200) => ({ status, text: async () => JSON.stringify(obj) });
const device = () => hpke.generateKeyPair();
const b64 = (buf) => Buffer.from(buf).toString('base64url');
const ctx = { uid: 'user-1', projectId: 'project-1' };

function exchangeReq(dev, extra = {}) {
  return { projectId: 'project-1', provider: 'box', operationId: uuid(), connectionId: 'box', code: CODE, redirectUri: REDIRECT, devicePublicKey: b64(dev.publicKey), ...extra };
}
function refreshReq(dev, extra = {}) {
  return { projectId: 'project-1', provider: 'box', operationId: uuid(), connectionId: 'box', refreshToken: OLD_RT, devicePublicKey: b64(dev.publicKey), ...extra };
}
function openResult(dev, res, req, kind, uid = 'user-1') {
  const fingerprint = crypto.createHash('sha256').update(kind === 'exchange' ? req.code : req.refreshToken).digest('hex');
  const info = sealInfo({ kind, uid, projectId: req.projectId, provider: req.provider, connectionId: req.connectionId, operationId: req.operationId, fingerprint });
  return JSON.parse(hpke.open(dev.privateKey, dev.publicKey, info, Buffer.from(res.sealed, 'base64url')).toString());
}

test('exchange: provider gets the secret, the device alone can open the sealed result', async () => {
  const { broker, calls } = setup();
  const dev = device(); const req = exchangeReq(dev);
  const res = await broker.exchange(ctx, req);
  assert.equal(res.ok, true);
  assert.equal(calls.length, 1);
  assert.match(String(calls[0].init.body), /client_secret=CLIENT-SECRET-VALUE/);
  assert.equal(JSON.stringify(res).includes(NEW_AT), false, 'response carries no plaintext token');
  const plain = openResult(dev, res, req, 'exchange');
  assert.equal(plain.access_token, NEW_AT);
  assert.equal(plain.refresh_token, NEW_RT);
  assert.equal(plain.scope, 'root_readonly');
});

test('idempotent retry with the same operationId returns the same sealed result and never calls the provider twice', async () => {
  const { broker, calls } = setup();
  const dev = device(); const req = exchangeReq(dev);
  const a = await broker.exchange(ctx, req);
  const b = await broker.exchange(ctx, req);
  assert.equal(calls.length, 1);
  assert.equal(b.replay, true);
  assert.equal(b.sealed, a.sealed);
});

test('v2 serverProjectId is the tenant boundary for idempotency', async () => {
  const { broker, calls, kv } = setup();
  const dev = device();
  const req = exchangeReq(dev, { projectId: undefined, serverProjectId: 'server-project-a' });
  const first = await broker.exchange({ uid: 'user-1' }, req);
  assert.equal(first.ok, true);
  const operation = [...kv._data.values()].find((value) => value.sealed);
  assert.equal(operation.serverProjectId, 'server-project-a');
  const conflict = await broker.exchange({ uid: 'user-1' }, { ...req, serverProjectId: 'server-project-b' });
  assert.equal(conflict.code, 'operation_conflict');
  assert.equal(calls.length, 1, 'a different server project is rejected before a provider retry');
});

test('server storage never holds a plaintext credential, and ack deletes the sealed copy', async () => {
  const { broker, kv } = setup();
  const dev = device(); const req = exchangeReq(dev);
  await broker.exchange(ctx, req);
  const dump = JSON.stringify([...kv._data.entries()]);
  for (const secret of [NEW_AT, NEW_RT, CODE, SECRET]) assert.equal(dump.includes(secret), false, `stored ${secret}`);
  const stored = [...kv._data.values()].find((d) => d.sealed);
  assert.ok(stored.expiresAtMs - 1_000_000 <= 15 * 60 * 1000, 'TTL cap 15 minutes');
  assert.deepEqual(await broker.ack(ctx, { projectId: 'project-1', operationId: req.operationId, provider: req.provider, connectionId: req.connectionId }), { ok: true });
  assert.equal([...kv._data.values()].some((d) => d.sealed), false);
});

test('ack by another user is rejected and does not delete', async () => {
  const { broker, kv } = setup();
  const dev = device(); const req = exchangeReq(dev);
  await broker.exchange(ctx, req);
  assert.equal((await broker.ack({ uid: 'attacker', projectId: 'project-1' }, { projectId: 'project-1', operationId: req.operationId, provider: req.provider, connectionId: req.connectionId })).code, 'operation_conflict');
  assert.equal([...kv._data.values()].some((d) => d.sealed), true);
});

test('a sealed result is bound to uid/operation: opening with another user\'s info fails', async () => {
  const { broker } = setup();
  const dev = device(); const req = exchangeReq(dev);
  const res = await broker.exchange(ctx, req);
  assert.throws(() => openResult(dev, res, req, 'exchange', 'someone-else'));
});

test('another user replaying a victim operationId gets a conflict, not the sealed result', async () => {
  const { broker, calls } = setup();
  const dev = device(); const req = exchangeReq(dev);
  await broker.exchange(ctx, req);
  const res = await broker.exchange({ uid: 'attacker', projectId: 'project-1' }, req);
  assert.equal(res.ok, false); assert.equal(res.code, 'operation_conflict'); assert.equal(res.sealed, undefined);
  assert.equal(calls.length, 1);
});

test('same operationId with a different code/token is a conflict', async () => {
  const { broker } = setup();
  const dev = device(); const req = exchangeReq(dev);
  await broker.exchange(ctx, req);
  assert.equal((await broker.exchange(ctx, { ...req, code: 'OTHER-CODE' })).code, 'operation_conflict');
});

test('refresh: concurrent refresh for one connection is blocked by the lease; lease frees after completion', async () => {
  let release; const gate = new Promise((r) => { release = r; });
  const { broker, calls } = setup({
    handler: async () => { await gate; return ok({ access_token: NEW_AT, refresh_token: NEW_RT, expires_in: 3600 }); },
  });
  const dev = device();
  const first = broker.refresh(ctx, refreshReq(dev));
  await new Promise((r) => setTimeout(r, 20));
  const second = await broker.refresh(ctx, refreshReq(dev, { refreshToken: 'ANOTHER-RT' }));
  assert.equal(second.code, 'lease_held'); assert.equal(second.retryable, true);
  release();
  assert.equal((await first).ok, true);
  assert.equal(calls.length, 1, 'provider was hit exactly once');
  const third = await broker.refresh(ctx, refreshReq(dev));
  assert.equal(third.ok, true);
});

test('a different connection or user is not blocked by someone else\'s lease', async () => {
  let release; const gate = new Promise((r) => { release = r; });
  const { broker } = setup({ handler: async () => { await gate; return ok({ access_token: NEW_AT, refresh_token: NEW_RT, expires_in: 60 }); } });
  const dev = device();
  const a = broker.refresh(ctx, refreshReq(dev));
  await new Promise((r) => setTimeout(r, 20));
  const b = broker.refresh({ uid: 'user-2', projectId: 'project-1' }, refreshReq(dev));
  release();
  assert.equal((await a).ok, true); assert.equal((await b).ok, true);
});

test('transient provider failure leaves no trace: the same operationId is retried against the provider', async () => {
  let n = 0;
  const { broker, calls } = setup({ handler: async () => (++n === 1 ? ok({}, 503) : ok({ access_token: NEW_AT, refresh_token: NEW_RT, expires_in: 60 })) });
  const dev = device(); const req = refreshReq(dev);
  const first = await broker.refresh(ctx, req);
  assert.deepEqual([first.ok, first.code, first.retryable], [false, 'provider_unavailable', true]);
  const second = await broker.refresh(ctx, req);
  assert.equal(second.ok, true); assert.equal(calls.length, 2);
});

test('refresh rate-limit and outage responses remain retryable even for rotating tokens', async () => {
  for (const status of [429, 503]) {
    const f = setup({ handler: async () => ok({ error: 'temporarily_unavailable' }, status) });
    const result = await f.broker.refresh(ctx, refreshReq(device()));
    assert.deepEqual([result.ok, result.code, result.retryable], [false, 'provider_unavailable', true]);
  }
});

test('Todoist refresh response may omit refresh_token and the previous token is preserved during its retry window', async () => {
  const f = setup({ enabled: ['todoist'], handler: async () => ok({ access_token: NEW_AT, expires_in: 3600 }) });
  const dev = device(); const req = refreshReq(dev, { provider: 'todoist' });
  const result = await f.broker.refresh(ctx, req);
  assert.equal(result.ok, true);
  const plain = openResult(dev, result, req, 'refresh');
  assert.equal(plain.refresh_token, OLD_RT);
});

test('invalid_grant is final: replay returns the same failure without calling the provider again', async () => {
  const { broker, calls } = setup({ handler: async () => ok({ error: 'invalid_grant' }, 400) });
  const dev = device(); const req = refreshReq(dev);
  assert.equal((await broker.refresh(ctx, req)).code, 'grant_rejected');
  assert.equal((await broker.refresh(ctx, req)).code, 'grant_rejected');
  assert.equal(calls.length, 1);
});

test('invalid_client is reported as an AIRI configuration problem, never as user re-auth', async () => {
  const { broker } = setup({ handler: async () => ok({ error: 'invalid_client' }, 401) });
  assert.equal((await broker.exchange(ctx, exchangeReq(device()))).code, 'provider_rejected_client');
});

test('validation: provider gate, redirect allow-list, ids, device key, verifier', async () => {
  const none = setup({ enabled: [] });
  assert.equal((await none.broker.exchange(ctx, exchangeReq(device()))).code, 'provider_not_enabled');
  const { broker, calls } = setup({ enabled: ['box', 'asana', 'trello'] });
  const dev = device();
  assert.equal((await broker.exchange(ctx, exchangeReq(dev, { provider: 'zapier' }))).code, 'provider_not_enabled');
  assert.equal((await broker.exchange(ctx, exchangeReq(dev, { provider: 'trello' }))).code, 'provider_not_enabled', 'no token url known');
  assert.equal((await broker.exchange(ctx, exchangeReq(dev, { redirectUri: 'https://evil.example/oauth/callback' }))).code, 'redirect_not_allowed');
  assert.equal((await broker.exchange(ctx, exchangeReq(dev, { redirectUri: 'airi://oauth/callback' }))).code, 'redirect_not_allowed');
  assert.equal((await broker.exchange(ctx, exchangeReq(dev, { operationId: 'not-a-uuid' }))).code, 'invalid_operation_id');
  assert.equal((await broker.exchange(ctx, exchangeReq(dev, { connectionId: '../x' }))).code, 'invalid_connection_id');
  assert.equal((await broker.exchange(ctx, exchangeReq(dev, { devicePublicKey: 'AAAA' }))).code, 'invalid_device_key');
  assert.equal((await broker.exchange(ctx, exchangeReq(dev, { code: '' }))).code, 'invalid_code');
  assert.equal((await broker.exchange(ctx, exchangeReq(dev, { codeVerifier: 'x'.repeat(50) }))).code, 'invalid_code_verifier', 'box does not use PKCE');
  assert.equal((await broker.exchange(ctx, exchangeReq(dev, { provider: 'asana', codeVerifier: 'short' }))).code, 'invalid_code_verifier');
  assert.equal(calls.length, 0, 'nothing reached a provider');
  const good = await broker.exchange(ctx, exchangeReq(dev, { provider: 'asana', codeVerifier: 'v'.repeat(64) }));
  assert.equal(good.ok, true);
  assert.match(String(calls[0].init.body), /code_verifier=/);
});

test('release evidence blocks a real legacy provider even when explicitly requested', async () => {
  const { broker, calls } = setup({ providers: PROVIDERS, enabled: ['box'] });
  const result = await broker.exchange(ctx, exchangeReq(device()));
  assert.equal(result.code, 'provider_not_enabled');
  assert.equal(calls.length, 0);
});

test('providers without refresh tokens (ClickUp) refuse refresh', async () => {
  const { broker } = setup({ enabled: ['clickup'] });
  assert.equal((await broker.refresh(ctx, refreshReq(device(), { provider: 'clickup' }))).code, 'refresh_unsupported');
});

test('basic-auth and JSON providers shape the provider request from data only', async () => {
  const f = setup({ enabled: ['canva', 'jira'] });
  const dev = device();
  await f.broker.refresh(ctx, refreshReq(dev, { provider: 'canva' }));
  assert.match(f.calls[0].init.headers.Authorization, /^Basic /);
  assert.equal(String(f.calls[0].init.body).includes('client_secret'), false);
  await f.broker.refresh(ctx, refreshReq(dev, { provider: 'jira', connectionId: 'jira' }));
  assert.equal(f.calls[1].init.headers['Content-Type'], 'application/json');
  assert.equal(JSON.parse(f.calls[1].init.body).client_secret, SECRET);
});

test('rate limit per user and provider', async () => {
  const { broker } = setup();
  const dev = device();
  let last;
  for (let i = 0; i < 12; i++) last = await broker.exchange(ctx, exchangeReq(dev));
  assert.equal(last.code, 'rate_limited');
  assert.equal((await broker.exchange({ uid: 'user-9', projectId: 'project-1' }, exchangeReq(dev))).ok, true);
});

test('expired operations are not trusted even before TTL deletion runs', async () => {
  const f = setup();
  const dev = device(); const req = exchangeReq(dev);
  await f.broker.exchange(ctx, req);
  f.advance(16 * 60 * 1000);
  const again = await f.broker.exchange(ctx, req);
  assert.equal(again.replay, false);
  assert.equal(f.calls.length, 2);
});

test('revoke: calls the provider revoke endpoint; unsupported providers answer honestly', async () => {
  const f = setup({ enabled: ['box', 'todoist'], handler: async () => ok({}, 200) });
  assert.deepEqual(await f.broker.revoke(ctx, { projectId: 'project-1', provider: 'box', connectionId: 'box', token: NEW_AT, tokenTypeHint: 'access_token' }), { ok: true, revoked: true });
  assert.match(f.calls[0].url, /box\.com\/oauth2\/revoke/);
  assert.deepEqual(await f.broker.revoke(ctx, { projectId: 'project-1', provider: 'todoist', connectionId: 'todoist', token: NEW_AT, tokenTypeHint: 'access_token' }), { ok: true, revoked: true });
});

test('logs: closed vocabulary only; no code, token, secret, verifier or redirect ever appears in logs or console', async () => {
  const consoleLines = [];
  const original = {};
  for (const m of ['log', 'info', 'warn', 'error', 'debug']) { original[m] = console[m]; console[m] = (...a) => consoleLines.push(a.join(' ')); }
  const f = setup({ enabled: ['box', 'asana'] });
  try {
    const dev = device();
    await f.broker.exchange(ctx, exchangeReq(dev));
    await f.broker.exchange(ctx, exchangeReq(dev, { provider: 'asana', codeVerifier: 'VERIFIER'.padEnd(50, 'x') }));
    await f.broker.refresh(ctx, refreshReq(dev));
    await f.broker.refresh(ctx, refreshReq(dev, { refreshToken: 'X' }));
    await f.broker.exchange(ctx, exchangeReq(dev, { code: 'bad', redirectUri: 'https://evil.example/' }));
  } finally { for (const m of Object.keys(original)) console[m] = original[m]; }
  const all = JSON.stringify(f.logs) + consoleLines.join('\n');
  for (const secret of [CODE, NEW_AT, NEW_RT, OLD_RT, SECRET, 'VERIFIER', REDIRECT, 'user-1']) assert.equal(all.includes(secret), false, `leaked ${secret}`);
  const allowed = new Set(['event', 'provider', 'kind', 'code', 'status']);
  for (const entry of f.logs) for (const k of Object.keys(entry)) assert.ok(allowed.has(k), `unexpected log field ${k}`);
});

test('static: clients cannot reach broker collections; TTL policy covers transient broker state', () => {
  const root = path.join(__dirname, '..', '..');
  const rules = fs.readFileSync(path.join(root, 'firestore.rules'), 'utf8');
  for (const c of ['brokerOperations', 'brokerLeases', 'brokerRate', 'brokerConnectionMetadata', 'brokerAuthorizationSessions', 'brokerConnectionEvents']) {
    assert.match(rules, new RegExp(`match /${c}/\\{id\\} \\{ allow read, write: if false; \\}`));
  }
  const idx = JSON.parse(fs.readFileSync(path.join(root, 'firestore.indexes.json'), 'utf8'));
  for (const c of ['brokerOperations', 'brokerLeases', 'brokerRate', 'brokerAuthorizationSessions']) {
    assert.ok(idx.fieldOverrides.some((o) => o.collectionGroup === c && o.fieldPath === 'expiresAt' && o.ttl === true), `ttl ${c}`);
  }
});
