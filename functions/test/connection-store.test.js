'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const {
  FirestoreConnectionRepository,
  COLLECTIONS,
  EVENT_TTL_MS,
} = require('../broker/connection-store');

class FakeFirestore {
  constructor() { this.data = new Map(); this.queue = Promise.resolve(); }
  _path(collection, id) { return `${collection}/${id}`; }
  collection(name) {
    return { doc: (id) => ({
      path: this._path(name, id),
      get: async () => this._snapshot(this._path(name, id)),
    }) };
  }
  _snapshot(path) {
    const value = this.data.get(path);
    return { exists: value !== undefined, data: () => structuredClone(value) };
  }
  runTransaction(callback) {
    const run = this.queue.then(async () => {
      const writes = [];
      let hasWritten = false;
      const tx = {
        get: async (ref) => {
          if (hasWritten) throw new Error('Firestore reads must precede writes');
          return this._snapshot(ref.path);
        },
        set: (ref, value) => { hasWritten = true; writes.push(['set', ref.path, structuredClone(value)]); },
        delete: (ref) => { hasWritten = true; writes.push(['delete', ref.path]); },
      };
      const result = await callback(tx);
      for (const [operation, path, value] of writes) {
        if (operation === 'set') this.data.set(path, value);
        else this.data.delete(path);
      }
      return result;
    });
    this.queue = run.catch(() => {});
    return run;
  }
}

const hashA = 'a'.repeat(64);
const hashB = 'b'.repeat(64);
function record(keyHash, state = 'AUTHORIZING', version = 1) {
  return {
    keyHash, airiUserId: keyHash === hashA ? 'user-a' : 'user-b',
    projectId: keyHash === hashA ? 'project-a' : 'project-b', providerId: 'example',
    connectionId: 'conn-a', adapterVersion: 2, authMode: 'CONFIDENTIAL_BROKER',
    tokenStorageMode: 'SERVER_VAULT', state, grantedScopes: [], requestedScopes: ['items:read'],
    health: { status: 'UNKNOWN' }, createdAtMs: 100, updatedAtMs: 100, version,
    explicitDisconnect: false,
  };
}
function event(keyHash, version, fromState, toState, type = 'AUTHORIZATION_STARTED') {
  return { keyHash, version, type, fromState, toState, atMs: 100 };
}

test('authorization session survives repository recreation and is consumed exactly once', async () => {
  const firestore = new FakeFirestore();
  const firstInstance = new FirestoreConnectionRepository(firestore);
  assert.equal(await firstInstance.beginAuthorization(record(hashA), null, 'durable-session-1', {
    keyHash: hashA, providerId: 'example', expiresAtMs: 60_100,
  }, event(hashA, 1, undefined, 'AUTHORIZING')), true);

  const newFunctionInstance = new FirestoreConnectionRepository(firestore);
  assert.deepEqual(await newFunctionInstance.consumeAuthorizationSession({
    sessionId: 'durable-session-1', keyHash: hashA, providerId: 'example', nowMs: 101,
  }), { status: 'consumed' });
  assert.deepEqual(await firstInstance.consumeAuthorizationSession({
    sessionId: 'durable-session-1', keyHash: hashA, providerId: 'example', nowMs: 102,
  }), { status: 'invalid' });
});

test('session is bound to the full hashed user/project/provider/connection key', async () => {
  const firestore = new FakeFirestore();
  const repository = new FirestoreConnectionRepository(firestore);
  await repository.beginAuthorization(record(hashA), null, 'isolated-session', {
    keyHash: hashA, providerId: 'example', expiresAtMs: 60_100,
  }, event(hashA, 1, undefined, 'AUTHORIZING'));
  assert.deepEqual(await repository.consumeAuthorizationSession({
    sessionId: 'isolated-session', keyHash: hashB, providerId: 'example', nowMs: 101,
  }), { status: 'invalid' });
  assert.deepEqual(await repository.consumeAuthorizationSession({
    sessionId: 'isolated-session', keyHash: hashA, providerId: 'example', nowMs: 101,
  }), { status: 'consumed' });
  assert.notEqual(hashA, hashB);
  assert.equal(await repository.get(hashB), null);
});

test('expired durable session is atomically removed and cannot be replayed', async () => {
  const repository = new FirestoreConnectionRepository(new FakeFirestore());
  await repository.beginAuthorization(record(hashA), null, 'expired-session', {
    keyHash: hashA, providerId: 'example', expiresAtMs: 100,
  }, event(hashA, 1, undefined, 'AUTHORIZING'));
  assert.deepEqual(await repository.consumeAuthorizationSession({
    sessionId: 'expired-session', keyHash: hashA, providerId: 'example', nowMs: 100,
  }), { status: 'expired' });
  assert.deepEqual(await repository.consumeAuthorizationSession({
    sessionId: 'expired-session', keyHash: hashA, providerId: 'example', nowMs: 101,
  }), { status: 'invalid' });
});

test('concurrent lifecycle writes with the same expected version cannot silently overwrite', async () => {
  const repository = new FirestoreConnectionRepository(new FakeFirestore());
  await repository.beginAuthorization(record(hashA), null, 'cas-session', {
    keyHash: hashA, providerId: 'example', expiresAtMs: 60_100,
  }, event(hashA, 1, undefined, 'AUTHORIZING'));
  const left = record(hashA, 'CONNECTED_UNVERIFIED', 2);
  const right = record(hashA, 'REAUTH_REQUIRED', 2);
  const results = await Promise.all([
    repository.compareAndSet(left, 1, event(hashA, 2, 'AUTHORIZING', 'CONNECTED_UNVERIFIED', 'AUTHORIZATION_COMPLETED')),
    repository.compareAndSet(right, 1, event(hashA, 2, 'AUTHORIZING', 'REAUTH_REQUIRED', 'AUTHORIZATION_REJECTED')),
  ]);
  assert.deepEqual(results.sort(), [false, true]);
  const stored = await repository.get(hashA);
  assert.equal(stored.version, 2);
  assert.ok(['CONNECTED_UNVERIFIED', 'REAUTH_REQUIRED'].includes(stored.state));
  const eventDocs = [...repository.firestore.data.keys()].filter((path) => path.startsWith(`${COLLECTIONS.EVENTS}/`));
  assert.equal(eventDocs.length, 2); // initial event plus exactly one winning update
});

test('expired or malformed/raw-error fields cannot enter Firestore metadata documents', async () => {
  const firestore = new FakeFirestore();
  const repository = new FirestoreConnectionRepository(firestore);
  await assert.rejects(repository.beginAuthorization({ ...record(hashA), accessToken: 'must-not-persist' }, null,
    'unsafe-session', { keyHash: hashA, providerId: 'example', expiresAtMs: 1000 }, event(hashA, 1, undefined, 'AUTHORIZING')),
  /Unsupported connection metadata field/);
  await repository.beginAuthorization(record(hashA), null, 'safe-session', {
    keyHash: hashA, providerId: 'example', expiresAtMs: 60_100,
  }, event(hashA, 1, undefined, 'AUTHORIZING'));
  const serialized = JSON.stringify([...firestore.data.entries()]);
  assert.equal(serialized.includes('accessToken'), false);
  assert.equal(serialized.includes('authorizationCode'), false);
  assert.equal(serialized.includes('secret'), false);
  assert.equal(serialized.includes('rawError'), false);
  const collections = [...firestore.data.keys()].map((path) => path.split('/')[0]);
  assert.ok(collections.includes(COLLECTIONS.CONNECTIONS));
  assert.ok(collections.includes(COLLECTIONS.AUTHORIZATION_SESSIONS));
  assert.ok(collections.includes(COLLECTIONS.EVENTS));
});

test('lifecycle events carry a Firestore TTL deadline without changing their safe payload', async () => {
  const firestore = new FakeFirestore();
  const repository = new FirestoreConnectionRepository(firestore);
  await repository.beginAuthorization(record(hashA), null, 'ttl-session', {
    keyHash: hashA, providerId: 'example', expiresAtMs: 60_100,
  }, event(hashA, 1, undefined, 'AUTHORIZING'));
  const eventDoc = [...firestore.data.entries()].find(([path]) => path.startsWith(`${COLLECTIONS.EVENTS}/`))?.[1];
  assert.ok(eventDoc);
  assert.equal(eventDoc.expiresAt.getTime(), 100 + EVENT_TTL_MS);
  assert.equal(eventDoc.accessToken, undefined);
  assert.equal(eventDoc.rawError, undefined);
});
