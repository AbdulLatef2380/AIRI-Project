'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { deleteAuthUser, deleteUserStorage } = require('../accountDeletion');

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
