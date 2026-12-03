'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { ProviderAdapterRegistry } = require('../broker/registry');
const {
  ConnectionManager,
  ConnectionManagerError,
  InMemoryConnectionRepository,
  hashConnectionKey,
} = require('../broker/connection-manager');

function providerSpec(overrides = {}) {
  return {
    contractVersion: 1,
    providerId: 'example',
    adapterVersion: 2,
    providerName: 'Example Provider',
    authMode: 'CONFIDENTIAL_BROKER',
    authorizationEndpoint: 'https://example.test/oauth/authorize',
    tokenEndpoint: 'https://example.test/oauth/token',
    refreshEndpoint: 'https://example.test/oauth/token',
    clientAuthentication: { kind: 'BODY' },
    pkce: 'UNVERIFIED',
    redirectPolicy: { kind: 'HTTPS_APP_LINK', exact: true, hosts: ['airi.example.test'] },
    authorizationParameters: {},
    scopeCatalog: [
      { id: 'items:read', permission: 'READ', description: 'Read items', implies: [] },
      { id: 'items:write', permission: 'WRITE', description: 'Write items', implies: [] },
    ],
    tokenPolicy: {
      accessToken: 'PROVIDER_DEFINED', refresh: 'PROVIDER_DEFINED', rotatesRefreshToken: true,
      refreshReuseWindowSeconds: 0, preserveRefreshTokenWhenOmitted: true, refreshFailureRequiresReauth: true,
    },
    health: {
      kind: 'AUTHENTICATED_PROBE', endpoint: 'https://api.example.test/v1/me', method: 'GET',
      requiredScopes: ['items:read'], timeoutMs: 10000, successStatuses: [200],
      revokedStatuses: [401], insufficientScopeStatuses: [403],
    },
    revocationEndpoint: 'https://example.test/oauth/revoke',
    revoke: { supported: true, accepts: 'EITHER', cascadesTokenFamily: 'UNKNOWN', localClearAlways: true },
    errorMapVersion: 1,
    officialDocs: ['https://docs.example.test/oauth'],
    evidenceStatus: 'DEVICE_VERIFIED',
    enabledInRelease: true,
    ...overrides,
  };
}

function setup(options = {}) {
  const registry = new ProviderAdapterRegistry([providerSpec()]);
  let now = 1000;
  const manager = new ConnectionManager({
    registry,
    now: () => now,
    idGenerator: (() => { let i = 0; return () => `session-${++i}`; })(),
    authorize: (key, caller) => Boolean(caller && caller.airiUserId === key.airiUserId && Array.isArray(caller.projectIds) && caller.projectIds.includes(key.projectId)),
    healthChecker: async () => ({ status: 'HEALTHY', ttlMs: 1000, safeCode: 'probe_ok' }),
    ...options,
  });
  return { manager, advance: (ms) => { now += ms; } };
}

const keyA = { airiUserId: 'user-a', projectId: 'project-a', providerId: 'example', connectionId: 'conn-a' };
const callerA = { airiUserId: 'user-a', projectIds: ['project-a'] };

async function authorizeConnection(manager, key = keyA, caller = callerA, scopes = ['items:read']) {
  const session = await manager.beginAuthorization({ key, requestedScopes: scopes, mode: 'DEVICE_HPKE', caller });
  return manager.completeAuthorization({ key, sessionId: session.sessionId, grantedScopes: scopes, caller });
}

test('authorization creates metadata-only CONNECTED_UNVERIFIED record', async () => {
  const { manager } = setup();
  const snapshot = await authorizeConnection(manager);
  assert.equal(snapshot.state, 'CONNECTED_UNVERIFIED');
  assert.equal(snapshot.tokenStorageMode, 'DEVICE_HPKE');
  assert.equal(snapshot.health.status, 'UNKNOWN');
  assert.equal('accessToken' in snapshot, false);
  assert.equal(snapshot.adapterVersion, 2);
});

test('cross-user and cross-project access is rejected even with connection id', async () => {
  const { manager } = setup();
  await authorizeConnection(manager);
  await assert.rejects(
    manager.get({ key: keyA, caller: { airiUserId: 'user-b', projectIds: ['project-a'] } }),
    (error) => error instanceof ConnectionManagerError && error.code === 'connection_forbidden',
  );
  await assert.rejects(
    manager.get({ key: keyA, caller: { airiUserId: 'user-a', projectIds: ['project-b'] } }),
    (error) => error.code === 'connection_forbidden',
  );
});

test('health is required before an access handle can be issued', async () => {
  const { manager } = setup();
  await authorizeConnection(manager);
  await assert.rejects(
    manager.requireHealthy({ key: keyA, action: { requiredScopes: ['items:read'] }, caller: callerA }),
    (error) => error.code === 'connection_not_healthy',
  );
  const health = await manager.healthCheck({ key: keyA, force: true, caller: callerA });
  assert.equal(health.state, 'HEALTHY');
  const handle = await manager.requireHealthy({ key: keyA, action: { requiredScopes: ['items:read'] }, caller: callerA });
  assert.equal(handle.type, 'AIRI_ACCESS_HANDLE');
  assert.equal(handle.keyHash, hashConnectionKey(keyA));
  assert.equal('accessToken' in handle, false);
});

test('Registry scope validation prevents write through read-only grant', async () => {
  const { manager } = setup();
  await authorizeConnection(manager);
  await manager.healthCheck({ key: keyA, force: true, caller: callerA });
  await assert.rejects(
    manager.requireHealthy({ key: keyA, action: { requiredScopes: ['items:write'] }, caller: callerA }),
    (error) => error.code === 'scope_insufficient' && error.details.missing.includes('items:write'),
  );
});

test('provider health outage becomes a safe typed failure without leaking provider text', async () => {
  const { manager } = setup({ healthChecker: async () => { throw new Error('SECRET provider body https://private.example/token'); } });
  await authorizeConnection(manager);
  const health = await manager.healthCheck({ key: keyA, force: true, caller: callerA });
  assert.equal(health.state, 'ERROR');
  assert.equal(health.status, 'FAILED');
  assert.equal(health.safeCode, 'provider_unavailable');
  assert.equal(JSON.stringify(health).includes('SECRET'), false);
  assert.equal(JSON.stringify(health).includes('private.example'), false);
});

test('health probe with insufficient scope degrades without reauthorizing valid metadata', async () => {
  const { manager } = setup({ healthChecker: async () => ({ status: 'DEGRADED', insufficientScope: true, safeCode: 'scope_insufficient' }) });
  await authorizeConnection(manager);
  const health = await manager.healthCheck({ key: keyA, force: true, caller: callerA });
  assert.equal(health.state, 'DEGRADED');
  const snapshot = await manager.get({ key: keyA, caller: callerA });
  assert.deepEqual(snapshot.grantedScopes, ['items:read']);
});

test('expired authorization session cannot complete and does not create a connection', async () => {
  const { manager, advance } = setup();
  const session = await manager.beginAuthorization({ key: keyA, requestedScopes: ['items:read'], mode: 'DEVICE_HPKE', caller: callerA });
  advance(10 * 60 * 1000 + 1);
  await assert.rejects(
    manager.completeAuthorization({ key: keyA, sessionId: session.sessionId, grantedScopes: ['items:read'], caller: callerA }),
    (error) => error.code === 'authorization_session_invalid',
  );
  const snapshot = await manager.get({ key: keyA, caller: callerA });
  assert.equal(snapshot.state, 'REAUTH_REQUIRED');
});

test('refresh failure requiring reauth transitions to REAUTH_REQUIRED', async () => {
  const { manager } = setup({ refreshHandler: async () => ({ ok: false, code: 'invalid_grant', reauthRequired: true }) });
  await authorizeConnection(manager);
  const result = await manager.refreshIfNeeded({ key: keyA, force: true, caller: callerA });
  assert.equal(result.state, 'REAUTH_REQUIRED');
});

test('refresh cleanup failure remains ERROR and blocks reuse until explicit cleanup succeeds', async () => {
  let clearCalls = 0;
  const vault = {
    put: async () => ({ ok: true }),
    get: async () => Buffer.from('opaque-refresh'),
    clear: async () => {
      clearCalls += 1;
      if (clearCalls === 1) throw new Error('secret manager unavailable');
      return { ok: true };
    },
  };
  const { manager } = setup({
    vault,
    refreshHandler: async () => ({ ok: false, code: 'vault_clear_failed', reauthRequired: true, credentialCleanupRequired: true }),
  });
  const session = await manager.beginAuthorization({ key: keyA, requestedScopes: ['items:read'], mode: 'SERVER_VAULT', caller: callerA });
  await manager.completeAuthorization({ key: keyA, sessionId: session.sessionId, callback: { credential: 'opaque-refresh' }, grantedScopes: ['items:read'], caller: callerA });
  const result = await manager.refreshIfNeeded({ key: keyA, force: true, caller: callerA });
  assert.equal(result.state, 'ERROR');
  const failed = await manager.get({ key: keyA, caller: callerA });
  assert.equal(failed.explicitDisconnect, true);
  assert.deepEqual(failed.grantedScopes, []);
  await assert.rejects(manager.beginAuthorization({ key: keyA, requestedScopes: ['items:read'], mode: 'SERVER_VAULT', caller: callerA }),
    (error) => error.code === 'vault_cleanup_required');
  const cleaned = await manager.disconnect({ key: keyA, caller: callerA });
  assert.equal(cleaned.state, 'DISCONNECTED');
  assert.equal(clearCalls, 2);
});

test('revoke performs local cleanup even when provider revoke fails', async () => {
  const { manager } = setup({ revokeHandler: async () => ({ ok: false, code: 'timeout' }) });
  await authorizeConnection(manager);
  const result = await manager.revoke({ key: keyA, caller: callerA });
  assert.equal(result.state, 'DISCONNECTED');
  assert.equal(result.providerRevoked, false);
  const snapshot = await manager.get({ key: keyA, caller: callerA });
  assert.equal(snapshot.state, 'DISCONNECTED');
  assert.deepEqual(snapshot.grantedScopes, []);
});

test('revoke performs local cleanup even when provider revoke throws raw provider details', async () => {
  const { manager } = setup({ revokeHandler: async () => { throw new Error('private token endpoint response'); } });
  await authorizeConnection(manager);
  const result = await manager.revoke({ key: keyA, caller: callerA });
  assert.equal(result.state, 'DISCONNECTED');
  assert.equal(result.providerRevoked, false);
  assert.equal(JSON.stringify(result).includes('private token'), false);
  const snapshot = await manager.get({ key: keyA, caller: callerA });
  assert.equal(snapshot.state, 'DISCONNECTED');
  assert.deepEqual(snapshot.grantedScopes, []);
});

test('SERVER_VAULT revoke deletes the local secret even when remote revocation fails', async () => {
  const cleared = [];
  const vault = {
    put: async () => ({ ok: true }),
    get: async () => Buffer.from('opaque-token'),
    clear: async (key) => { cleared.push(key.connectionId); return { ok: true }; },
  };
  const { manager } = setup({ vault, revokeHandler: async () => ({ ok: false, code: 'timeout' }) });
  const session = await manager.beginAuthorization({ key: keyA, requestedScopes: ['items:read'], mode: 'SERVER_VAULT', caller: callerA });
  await manager.completeAuthorization({ key: keyA, sessionId: session.sessionId, callback: { credential: 'opaque-token' }, grantedScopes: ['items:read'], caller: callerA });

  const result = await manager.revoke({ key: keyA, caller: callerA });
  assert.deepEqual(cleared, ['conn-a']);
  assert.equal(result.state, 'DISCONNECTED');
  assert.equal(result.providerRevoked, false);
  assert.equal((await manager.get({ key: keyA, caller: callerA })).state, 'DISCONNECTED');
});

test('SERVER_VAULT cleanup failure does not claim disconnect and blocks reuse until cleanup retry', async () => {
  let clearCalls = 0;
  const vault = {
    put: async () => ({ ok: true }),
    get: async () => Buffer.from('opaque-token'),
    clear: async () => {
      clearCalls += 1;
      if (clearCalls === 1) throw new Error('secret-manager failure with private details');
      return { ok: true };
    },
  };
  const { manager } = setup({ vault });
  const session = await manager.beginAuthorization({ key: keyA, requestedScopes: ['items:read'], mode: 'SERVER_VAULT', caller: callerA });
  await manager.completeAuthorization({ key: keyA, sessionId: session.sessionId, callback: { credential: 'opaque-token' }, grantedScopes: ['items:read'], caller: callerA });

  await assert.rejects(manager.disconnect({ key: keyA, caller: callerA }),
    (error) => error.code === 'vault_clear_failed' && !error.message.includes('private details'));
  const failed = await manager.get({ key: keyA, caller: callerA });
  assert.equal(failed.state, 'ERROR');
  assert.equal(failed.explicitDisconnect, true);
  assert.deepEqual(failed.grantedScopes, []);
  assert.equal(JSON.stringify(failed).includes('opaque-token'), false);
  await assert.rejects(manager.beginAuthorization({ key: keyA, requestedScopes: ['items:read'], mode: 'SERVER_VAULT', caller: callerA }),
    (error) => error.code === 'vault_cleanup_required');

  const retried = await manager.disconnect({ key: keyA, caller: callerA });
  assert.equal(retried.state, 'DISCONNECTED');
  assert.equal(clearCalls, 2);
});

test('disconnect is idempotent after local cleanup', async () => {
  const { manager } = setup();
  await authorizeConnection(manager);
  const first = await manager.disconnect({ key: keyA, caller: callerA });
  const second = await manager.disconnect({ key: keyA, caller: callerA });
  assert.equal(first.state, 'DISCONNECTED');
  assert.equal(second.alreadyDisconnected, true);
});

test('repository can be replaced without changing manager lifecycle behavior', async () => {
  const repository = new InMemoryConnectionRepository();
  const { manager } = setup({ repository });
  await authorizeConnection(manager);
  assert.ok(await repository.get(hashConnectionKey(keyA)));
});

test('disabled providers cannot start authorization', async () => {
  const registry = new ProviderAdapterRegistry([providerSpec({ evidenceStatus: 'DOCS_VERIFIED', enabledInRelease: false })]);
  const manager = new ConnectionManager({ registry, authorize: (key, caller) => caller && caller.airiUserId === key.airiUserId && caller.projectIds?.includes(key.projectId) });
  await assert.rejects(
    manager.beginAuthorization({ key: keyA, requestedScopes: ['items:read'], mode: 'DEVICE_HPKE', caller: callerA }),
    (error) => error.code === 'provider_not_enabled',
  );
});

test('project-aware authorizer is mandatory and missing project membership denies access', async () => {
  const registry = new ProviderAdapterRegistry([providerSpec()]);
  assert.throws(() => new ConnectionManager({ registry }), /trusted project-membership authorizer/);
  const { manager } = setup();
  await authorizeConnection(manager);
  await assert.rejects(
    manager.get({ key: keyA, caller: { airiUserId: 'user-a' } }),
    (error) => error.code === 'connection_forbidden',
  );
});

test('SERVER_VAULT is rejected until an actual vault implementation exists', async () => {
  const { manager } = setup();
  await assert.rejects(
    manager.beginAuthorization({ key: keyA, requestedScopes: ['items:read'], mode: 'SERVER_VAULT', caller: callerA }),
    (error) => error.code === 'storage_mode_unavailable',
  );
});

test('disabled provider still permits local disconnect but never calls remote revoke', async () => {
  const repository = new InMemoryConnectionRepository();
  const enabled = setup({ repository });
  await authorizeConnection(enabled.manager);
  let revokeCalls = 0;
  const registry = new ProviderAdapterRegistry([providerSpec({ evidenceStatus: 'DOCS_VERIFIED', enabledInRelease: false })]);
  const disabled = new ConnectionManager({
    registry, repository,
    authorize: (key, caller) => caller && caller.airiUserId === key.airiUserId && caller.projectIds?.includes(key.projectId),
    revokeHandler: async () => { revokeCalls += 1; return { ok: true }; },
  });
  const result = await disabled.revoke({ key: keyA, caller: callerA });
  assert.equal(result.state, 'DISCONNECTED');
  assert.equal(result.providerRevoked, false);
  assert.equal(revokeCalls, 0);
});

test('deployed production construction fails closed without a durable repository', () => {
  const registry = new ProviderAdapterRegistry([providerSpec()]);
  const previous = process.env.K_SERVICE;
  process.env.K_SERVICE = 'test-cloud-function';
  try {
    assert.throws(() => new ConnectionManager({ registry }), /requires a durable repository in production/);
  } finally {
    if (previous === undefined) delete process.env.K_SERVICE;
    else process.env.K_SERVICE = previous;
  }
});

test('async authorizer must resolve to literal true; Promise false and rejection fail closed', async () => {
  const registry = new ProviderAdapterRegistry([providerSpec()]);
  const denied = new ConnectionManager({ registry, authorize: async () => false });
  await assert.rejects(
    denied.beginAuthorization({ key: keyA, requestedScopes: ['items:read'], mode: 'DEVICE_HPKE', caller: callerA }),
    (error) => error.code === 'connection_forbidden',
  );
  const rejected = new ConnectionManager({ registry, authorize: async () => { throw new Error('membership read failed'); } });
  await assert.rejects(
    rejected.beginAuthorization({ key: keyA, requestedScopes: ['items:read'], mode: 'DEVICE_HPKE', caller: callerA }),
    (error) => error.code === 'connection_forbidden',
  );
});
