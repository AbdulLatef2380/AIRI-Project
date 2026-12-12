'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { deleteAuthUser, deleteUserStorage, claimDeletionFence } = require('../accountDeletion');

test('deleteAuthUser deletes the user', async () => {
  const calls = [];
  const r = await deleteAuthUser({ deleteUser: async (u) => { calls.push(u); } }, 'u1');
  assert.strictEqual(r, 'deleted');
  assert.deepStrictEqual(calls, ['u1']);
});

test('deleteAuthUser treats a missing user as success', async () => {
  const auth = { deleteUser: async () => { const e = new Error('x'); e.code = 'auth/user-not-found'; throw e; } };
  assert.strictEqual(await deleteAuthUser(auth, 'u1'), 'absent');
});

test('deleteAuthUser rethrows other errors so the request is retried', async () => {
  const auth = { deleteUser: async () => { const e = new Error('x'); e.code = 'auth/internal-error'; throw e; } };
  await assert.rejects(() => deleteAuthUser(auth, 'u1'));
});

test('deleteUserStorage uses the per-user prefix and never throws', async () => {
  let seen;
  assert.strictEqual(await deleteUserStorage({ deleteFiles: async (o) => { seen = o; } }, 'u1'), 'deleted');
  assert.strictEqual(seen.prefix, 'users/u1/');
  assert.strictEqual(await deleteUserStorage({ deleteFiles: async () => { throw new Error('boom'); } }, 'u1'), 'skipped');
  assert.strictEqual(await deleteUserStorage(null, 'u1'), 'skipped');
});

test('claimDeletionFence is idempotent for the same request', async () => {
  let stored = null;
  const db = {
    doc: () => ({ path: 'accountDeletionFences/u1' }),
    runTransaction: async (work) => work({
      get: async () => ({ exists: Boolean(stored), data: () => stored }),
      create: (_ref, data) => { stored = data; },
    }),
  };
  assert.strictEqual(await claimDeletionFence(db, 'u1', 'r1'), true);
  assert.strictEqual(await claimDeletionFence(db, 'u1', 'r1'), true);
  assert.strictEqual(stored.requestId, 'r1');
});

test('claimDeletionFence rejects a different request for the same account', async () => {
  const db = {
    doc: () => ({ path: 'accountDeletionFences/u1' }),
    runTransaction: async (work) => work({
      get: async () => ({ exists: true, data: () => ({ requestId: 'r1' }) }),
      create: () => { throw new Error('must not create'); },
    }),
  };
  assert.strictEqual(await claimDeletionFence(db, 'u1', 'r2'), false);
});
