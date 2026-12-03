'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { GcpSecretVault, keyDigest, secretName } = require('../broker/secret-vault');

function fakeClient() {
  const secrets = new Map();
  return {
    secrets,
    async createSecret({ secretId }) {
      if (secrets.has(secretId)) { const error = new Error('exists'); error.code = 6; throw error; }
      secrets.set(secretId, []);
      return [{}];
    },
    async addSecretVersion({ parent, payload }) {
      const id = parent.split('/').pop();
      if (!secrets.has(id)) { const error = new Error('missing'); error.code = 5; throw error; }
      secrets.get(id).push(Buffer.from(payload.data));
      return [{}];
    },
    async accessSecretVersion({ name }) {
      const id = name.split('/')[3];
      const values = secrets.get(id);
      if (!values) { const error = new Error('missing'); error.code = 5; throw error; }
      return [{ payload: { data: values.at(-1) } }];
    },
    async deleteSecret({ name }) {
      const id = name.split('/')[3];
      if (!secrets.delete(id)) { const error = new Error('missing'); error.code = 5; throw error; }
    },
  };
}

const key = { airiUserId: 'user-1', projectId: 'project-1', providerId: 'github', connectionId: 'conn-1' };

test('Vault hashes the complete tenant key and never uses raw identity in secret name', () => {
  const digest = keyDigest(key);
  assert.match(digest, /^[a-f0-9]{64}$/);
  assert.equal(secretName('airi-prod', digest), `projects/airi-prod/secrets/airi-${digest}`);
  assert.equal(secretName('airi-prod', digest).includes('user-1'), false);
});

test('Vault v2 tenant aliases preserve identity and isolate server projects', () => {
  assert.equal(
    keyDigest(key),
    keyDigest({ subjectUid: 'user-1', serverProjectId: 'project-1', providerId: 'github', connectionId: 'conn-1' }),
  );
  assert.notEqual(keyDigest(key), keyDigest({ ...key, serverProjectId: 'project-2' }));
});

test('Vault creates, rotates, reads latest, and clears secret versions', async () => {
  const client = fakeClient();
  const vault = new GcpSecretVault({ projectId: 'airi-prod', client });
  await vault.put(key, 'token-v1');
  await vault.put(key, 'token-v2');
  assert.equal((await vault.get(key)).toString(), 'token-v2');
  assert.equal((await vault.get({ ...key, connectionId: 'other' })), null);
  await vault.clear(key);
  assert.equal(await vault.get(key), null);
});

test('Vault rejects malformed keys and values before calling provider', async () => {
  const client = fakeClient();
  const vault = new GcpSecretVault({ projectId: 'airi-prod', client });
  await assert.rejects(() => vault.put({ ...key, projectId: '' }, 'token'), /vault key is invalid/);
  await assert.rejects(() => vault.put(key, ''), /vault value is invalid/);
});
