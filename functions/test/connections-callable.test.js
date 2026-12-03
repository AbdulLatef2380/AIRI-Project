'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const Module = require('node:module');

// connections.js constructs Firebase-backed dependencies at module load. Keep the
// callable layer real (including firebase-functions' .run) while isolating those
// external resources and the domain manager at this module boundary.
let membershipDecision = true;
let managerError;
const calls = [];
const fakeManager = Object.fromEntries([
  'beginAuthorization', 'completeAuthorization', 'get', 'healthCheck',
  'refreshIfNeeded', 'accessToken', 'list', 'revoke', 'disconnect',
].map((name) => [name, async (arg) => {
  calls.push({ name, arg });
  if (managerError) throw managerError;
  return { method: name };
}]));
class FakeConnectionManagerError extends Error {
  constructor(code, message) { super(message); this.name = 'ConnectionManagerError'; this.code = code; }
}
const originalLoad = Module._load;
Module._load = function(request, parent, isMain) {
  if (parent && parent.filename.endsWith('/functions/connections.js')) {
    if (request === 'firebase-admin/firestore') return { getFirestore: () => ({}) };
    if (request === './broker/connection-store') return { FirestoreConnectionRepository: class {
      async get() { return null; }
      async listProject() { return []; }
    } };
    if (request === './membership/project-membership') return { createProjectMembershipRepository: () => ({ authorize: async () => membershipDecision }) };
    if (request === './broker/connection-manager') return {
      ConnectionManager: class { constructor() { return fakeManager; } },
      ConnectionManagerError: FakeConnectionManagerError,
      hashConnectionKey: () => 'key',
    };
  }
  return originalLoad.call(this, request, parent, isMain);
};
let fns;
try { fns = require('../connections'); } finally { Module._load = originalLoad; }
const valid = { serverProjectId: 'project1', provider: 'provider1', connectionId: 'conn1' };
const req = (data = valid, auth = { uid: 'user1' }, app = { appId: 'test-app' }) => ({ data, auth, app });
const invoke = (name, request) => fns[name].run(request);

test('callable exports are Firebase callable handlers with .run', () => {
  for (const name of ['connectionBeginAuthorization', 'connectionCompleteAuthorization', 'connectionStatus', 'connectionHealth', 'connectionRefresh', 'connectionAccessToken', 'connectionList', 'connectionRevoke', 'connectionDisconnect']) {
    assert.equal(typeof fns[name].run, 'function', name);
    assert.equal(fns[name].__endpoint.callableTrigger !== undefined, true, name);
  }
});

test('auth and request.app are enforced by the real exported wrapper', async () => {
  await assert.rejects(invoke('connectionStatus', req(valid, null)), (e) => e.code === 'unauthenticated');
  await assert.rejects(invoke('connectionStatus', req(valid, { uid: 'user1' }, null)), (e) => e.code === 'failed-precondition' && /App Check/.test(e.message));
});

test('invalid data is rejected before manager invocation', async () => {
  calls.length = 0;
  await assert.rejects(invoke('connectionStatus', req({ ...valid, connectionId: 'bad/id' })), (e) => e.code === 'invalid-argument');
  await assert.rejects(invoke('connectionBeginAuthorization', req({ ...valid, mode: 'oauth', requestedScopes: 'not-array' })), (e) => e.code === 'invalid-argument');
  assert.equal(calls.length, 0);
});

test('valid status, begin, and list requests are routed with validated inputs', async () => {
  calls.length = 0;
  assert.deepEqual(await invoke('connectionStatus', req()), { method: 'get' });
  assert.deepEqual(await invoke('connectionBeginAuthorization', req({ ...valid, mode: 'oauth', requestedScopes: ['read'] })), { method: 'beginAuthorization' });
  assert.deepEqual(await invoke('connectionList', req({ serverProjectId: 'project1' })), { method: 'list' });
  assert.deepEqual(calls.map((c) => c.name), ['get', 'beginAuthorization', 'list']);
  assert.equal(calls[0].arg.key.subjectUid, 'user1');
  assert.equal(calls[1].arg.requestedScopes[0], 'read');
});

test('project membership denial rejects access without invoking manager', async () => {
  calls.length = 0;
  membershipDecision = false;
  try {
    await assert.rejects(invoke('connectionStatus', req()), (e) => e.code === 'permission-denied');
    await assert.rejects(invoke('connectionList', req({ serverProjectId: 'project1' })), (e) => e.code === 'permission-denied');
    assert.equal(calls.length, 0);
  } finally { membershipDecision = true; }
});

test('ConnectionManagerError becomes a stable HttpsError without provider text or stack', async () => {
  managerError = new FakeConnectionManagerError('provider_exchange_failed', 'SECRET_PROVIDER_RESPONSE\n at private-stack.js:42');
  try {
    await assert.rejects(invoke('connectionStatus', req()), (e) => {
      assert.equal(e.code, 'failed-precondition');
      assert.equal(e.message, 'provider_exchange_failed');
      assert.equal(e.message.includes('SECRET_PROVIDER_RESPONSE'), false);
      assert.equal(e.message.includes('private-stack'), false);
      return true;
    });
  } finally { managerError = null; }
});
