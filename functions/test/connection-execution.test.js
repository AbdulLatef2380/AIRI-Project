'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const hpke = require('../broker/hpke');
const { sealInfo } = require('../broker/canonical');
const { ProviderAdapterRegistry } = require('../broker/registry');
const { ConnectionManager, hashConnectionKey } = require('../broker/connection-manager');
const { InMemoryConnectionRepository } = require('../broker/connection-store');
const { createConnectionExecution } = require('../broker/connection-execution');

function spec() { return { contractVersion: 1, providerId: 'example', adapterVersion: 1, providerName: 'Example', authMode: 'CONFIDENTIAL_BROKER', authorizationEndpoint: 'https://example.test/auth', tokenEndpoint: 'https://example.test/token', refreshEndpoint: 'https://example.test/token', revocationEndpoint: 'https://example.test/revoke', clientAuthentication: { kind: 'BODY' }, pkce: 'UNVERIFIED', redirectPolicy: { kind: 'HTTPS_APP_LINK', exact: true, hosts: ['airi.test'] }, officialDocs: ['https://example.test/docs'], scopeCatalog: [{ id: 'read', permission: 'READ', description: 'read', implies: [] }], tokenPolicy: { accessToken: 'PROVIDER_DEFINED', refresh: 'PROVIDER_DEFINED', rotatesRefreshToken: true, refreshReuseWindowSeconds: 0, preserveRefreshTokenWhenOmitted: true, refreshFailureRequiresReauth: true }, health: { kind: 'AUTHENTICATED_PROBE', endpoint: 'https://example.test/me', method: 'GET', timeoutMs: 1000, successStatuses: [200], revokedStatuses: [401], insufficientScopeStatuses: [403], requiredScopes: ['read'] }, revoke: { supported: true, accepts: 'EITHER', cascadesTokenFamily: 'UNKNOWN', localClearAlways: true }, errorMapVersion: 1, evidenceStatus: 'DEVICE_VERIFIED', enabledInRelease: true }; }
const key = { subjectUid: 'u1', serverProjectId: 'p1', providerId: 'example', connectionId: 'c1' };
const caller = { uid: 'u1', operation: 'read' };
const allow = (k, c) => c && c.uid === k.subjectUid;

function manager(options = {}) {
  const registry = new ProviderAdapterRegistry([spec()]);
  return new ConnectionManager({ registry, repository: options.repository || new InMemoryConnectionRepository(), authorize: allow, healthChecker: options.healthChecker || (async () => ({ status: 'HEALTHY', ttlMs: 1000 })), accessTokenHandler: options.accessTokenHandler, ...options });
}

async function connected(m, k = key, c = caller) {
  const started = await m.beginAuthorization({ key: k, requestedScopes: ['read'], mode: 'DEVICE_HPKE', caller: c });
  await m.completeAuthorization({ key: k, sessionId: started.sessionId, grantedScopes: ['read'], caller: c });
  await m.healthCheck({ key: k, force: true, caller: c });
}

test('metadata listing is restricted to the exact subject and server project', async () => {
  const repository = new InMemoryConnectionRepository();
  const m = manager({ repository });
  await connected(m);
  await connected(m, { ...key, subjectUid: 'u2' }, { uid: 'u2', operation: 'read' });
  assert.equal((await m.list({ subjectUid: 'u1', serverProjectId: 'p1', caller: { uid: 'u1', serverProjectId: 'p1' } })).length, 1);
  assert.equal((await m.list({ subjectUid: 'u1', serverProjectId: 'p2', caller: { uid: 'u1', serverProjectId: 'p2' } })).length, 0);
});

test('accessToken requires healthy state and returns only a sealed result', async () => {
  const dev = hpke.generateKeyPair();
  const m = manager({ accessTokenHandler: async ({ record, context }) => {
    const info = sealInfo({ kind: 'accessToken', uid: record.subjectUid, serverProjectId: record.serverProjectId, provider: record.providerId, connectionId: record.connectionId, operationId: context.operationId, fingerprint: crypto.createHash('sha256').update(record.keyHash).digest('hex') });
    return { sealed: hpke.seal(dev.publicKey, info, Buffer.from(JSON.stringify({ access_token: 'SECRET-ACCESS' }))).toString('base64url'), suite: hpke.SUITE };
  }});
  await connected(m);
  const result = await m.accessToken({ key, action: { requiredScopes: ['read'] }, caller, context: { operationId: 'op-1', devicePublicKey: dev.publicKey.toString('base64url') } });
  assert.equal(result.accessToken, undefined);
  assert.equal(JSON.stringify(result).includes('SECRET-ACCESS'), false);
});

test('manager rejects unsafe access handler output containing plaintext tokens', async () => {
  const m = manager({ accessTokenHandler: async () => ({ accessToken: 'must-not-leak' }) });
  await connected(m);
  await assert.rejects(m.accessToken({ key, action: { requiredScopes: ['read'] }, caller }), (error) => error.code === 'token_response_malformed');
});

test('Vault refresh rotation stores the new refresh credential and invalid_grant clears it', async () => {
  let stored = 'OLD'; let mode = 'success';
  const vault = { async get() { return Buffer.from(stored); }, async put(_key, value) { stored = Buffer.from(value).toString(); }, async clear() { stored = null; } };
  const provider = spec();
  const fetchImpl = async () => mode === 'success' ? { ok: true, status: 200, text: async () => JSON.stringify({ access_token: 'AT', refresh_token: 'NEW', expires_in: 60 }) } : { ok: false, status: 400, text: async () => JSON.stringify({ error: 'invalid_grant' }) };
  const execution = createConnectionExecution({ fetchImpl, vault, getClientId: () => 'id', getClientSecret: () => 'secret' });
  const record = { ...key, tokenStorageMode: 'SERVER_VAULT', keyHash: hashConnectionKey(key) };
  assert.equal((await execution.refresh({ provider, record })).ok, true);
  assert.equal(stored, 'NEW');
  mode = 'invalid';
  const failed = await execution.refresh({ provider, record });
  assert.equal(failed.reauthRequired, true);
  assert.equal(stored, null);
});

test('DEVICE_HPKE accessToken refreshes with the device credential and seals only the access token', async () => {
  const dev = hpke.generateKeyPair();
  const record = { ...key, tokenStorageMode: 'DEVICE_HPKE', keyHash: hashConnectionKey(key) };
  const execution = createConnectionExecution({
    fetchImpl: async () => ({
      ok: true,
      status: 200,
      text: async () => JSON.stringify({ access_token: 'ACCESS-ONLY', refresh_token: 'ROTATED-REFRESH', expires_in: 60 }),
    }),
    getClientId: () => 'id',
    getClientSecret: () => 'secret',
  });
  const operationId = 'device-op-1';
  const credential = 'DEVICE-REFRESH';
  const result = await execution.accessToken({
    provider: spec(),
    record,
    context: {
      credential,
      operationId,
      devicePublicKey: dev.publicKey.toString('base64url'),
    },
  });
  assert.equal(result.accessToken, undefined);
  assert.equal(JSON.stringify(result).includes('ACCESS-ONLY'), false);
  const info = sealInfo({
    kind: 'accessToken', uid: record.subjectUid, serverProjectId: record.serverProjectId,
    provider: record.providerId, connectionId: record.connectionId, operationId,
    fingerprint: crypto.createHash('sha256').update(credential).digest('hex'),
  });
  const opened = hpke.open(dev.privateKey, dev.publicKey, info, Buffer.from(result.sealed, 'base64url'));
  assert.deepEqual(JSON.parse(opened.toString('utf8')), { access_token: 'ACCESS-ONLY', expires_in: 60, refresh_token: 'ROTATED-REFRESH' });
});

test('SERVER_VAULT never places a rotated refresh token in the HPKE payload', async () => {
  const dev = hpke.generateKeyPair();
  const record = { ...key, tokenStorageMode: 'SERVER_VAULT', keyHash: hashConnectionKey(key) };
  const vault = { async get() { return Buffer.from('OLD-REFRESH'); }, async put() {}, async clear() {} };
  const execution = createConnectionExecution({
    vault,
    fetchImpl: async () => ({ ok: true, status: 200, text: async () => JSON.stringify({ access_token: 'SERVER-ACCESS', refresh_token: 'SERVER-ROTATED', expires_in: 60 }) }),
    getClientId: () => 'id', getClientSecret: () => 'secret',
  });
  const operationId = 'server-op-1';
  const result = await execution.accessToken({ provider: spec(), record, context: {
    operationId, devicePublicKey: dev.publicKey.toString('base64url'),
  }});
  const info = sealInfo({ kind: 'accessToken', uid: record.subjectUid, serverProjectId: record.serverProjectId,
    provider: record.providerId, connectionId: record.connectionId, operationId,
    fingerprint: crypto.createHash('sha256').update(record.keyHash).digest('hex') });
  const opened = JSON.parse(hpke.open(dev.privateKey, dev.publicKey, info, Buffer.from(result.sealed, 'base64url')).toString('utf8'));
  assert.deepEqual(opened, { access_token: 'SERVER-ACCESS', expires_in: 60 });
});

test('refresh uses a distinct provider refresh endpoint when declared', async () => {
  const provider = spec();
  provider.tokenEndpoint = 'https://example.test/oauth/token';
  provider.refreshEndpoint = 'https://example.test/oauth/refresh';
  const calls = [];
  const vault = { async get() { return Buffer.from('REFRESH'); }, async put() {}, async clear() {} };
  const execution = createConnectionExecution({
    vault,
    fetchImpl: async (url) => {
      calls.push(url);
      return { ok: true, status: 200, text: async () => JSON.stringify({ access_token: 'AT', refresh_token: 'RT2' }) };
    },
    getClientId: () => 'id', getClientSecret: () => 'secret',
  });
  const record = { ...key, tokenStorageMode: 'SERVER_VAULT' };
  assert.equal((await execution.refresh({ provider, record })).ok, true);
  assert.deepEqual(calls, ['https://example.test/oauth/refresh']);
});

test('missing token endpoints fail closed before provider transport', async () => {
  const provider = spec();
  provider.tokenEndpoint = undefined;
  provider.refreshEndpoint = undefined;
  let calls = 0;
  const vault = { async get() { return Buffer.from('REFRESH'); }, async put() {}, async clear() {} };
  const execution = createConnectionExecution({
    vault,
    fetchImpl: async () => { calls += 1; throw new Error('must not be called'); },
    getClientId: () => 'id', getClientSecret: () => 'secret',
  });
  await assert.rejects(execution.exchange({ provider, callback: { authorizationCode: 'code', redirectUri: 'https://example.test/callback' } }), /provider_not_configured/);
  const result = await execution.refresh({ provider, record: { ...key, tokenStorageMode: 'SERVER_VAULT' } });
  assert.equal(result.code, 'provider_not_configured');
  assert.equal(calls, 0);
});
