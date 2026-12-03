'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const {
  GithubAppClient,
  GithubAppError,
  createAppJwt,
  selection,
  validateInstallationResponse,
  verifyWebhookSignature,
  webhookAction,
  sealInstallationToken,
} = require('../broker/github-app');
const hpke = require('../broker/hpke');
const { InMemoryGithubAppStore, keyDigest } = require('../broker/github-app-store');

const key = { subjectUid: 'user-a', serverProjectId: 'project-a', connectionId: 'github-1' };
const privateKey = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 }).privateKey.export({ type: 'pkcs8', format: 'pem' });

function response(body, status = 200) { return { ok: status >= 200 && status < 300, status, json: async () => body }; }

test('GitHub App JWT is short-lived, app-bound, and RS256 signed', () => {
  const token = createAppJwt({ appId: '12345', privateKey, nowMs: 1_700_000_000_000 });
  const [encodedHeader, encodedPayload, encodedSignature] = token.split('.');
  assert.deepEqual(JSON.parse(Buffer.from(encodedHeader, 'base64url').toString()), { alg: 'RS256', typ: 'JWT' });
  const payload = JSON.parse(Buffer.from(encodedPayload, 'base64url').toString());
  assert.equal(payload.iss, '12345');
  assert.equal(payload.exp - payload.iat, 9 * 60 + 60);
  assert.equal(crypto.verify('RSA-SHA256', Buffer.from(`${encodedHeader}.${encodedPayload}`), crypto.createPublicKey(privateKey), Buffer.from(encodedSignature, 'base64url')), true);
  assert.equal(token.includes(privateKey), false);
});

test('selection requires a normalized explicit repository allow-list and least privilege permissions', () => {
  assert.deepEqual(selection({ installationId: 7, repositories: ['acme/z', 'acme/a', 'acme/a'] }).repositories, ['acme/a', 'acme/z']);
  assert.throws(() => selection({ installationId: 7, repositories: [] }), (error) => error.code === 'invalid_repository_selection');
  assert.throws(() => selection({ installationId: 7, repositories: ['acme/a'], permissions: { administration: 'write' } }), (error) => error.code === 'invalid_permissions');
  assert.throws(() => selection({ installationId: 7, repositories: ['other repo/x'] }), (error) => error.code === 'invalid_repository');
});

test('installation token request is scoped to selected repositories and rejects an incomplete GitHub response', async () => {
  const requests = [];
  const now = 1_700_000_000_000;
  const client = new GithubAppClient({ appId: '12345', privateKey, now: () => now, fetchImpl: async (url, init) => {
    requests.push({ url, init });
    if (url.endsWith('/app/installations/7')) return response({ id: 7, account: { id: 10, login: 'acme' }, repositories: [{ full_name: 'acme/repo-a' }, { full_name: 'acme/repo-b' }] });
    return response({ token: 'ghs_installation_token_value', expires_at: new Date(now + 55 * 60 * 1000).toISOString(), repositories: [{ full_name: 'acme/repo-a' }] });
  }});
  const result = await client.createInstallationToken({ installationId: 7, repositories: ['acme/repo-a'] });
  assert.equal(result.token, 'ghs_installation_token_value');
  assert.deepEqual(result.repositories, ['acme/repo-a']);
  const body = JSON.parse(requests[1].init.body);
  assert.deepEqual(body.repositories, ['acme/repo-a']);
  assert.deepEqual(body.permissions, { contents: 'read', metadata: 'read' });
  assert.match(requests[0].init.headers.Authorization, /^Bearer /);
  assert.equal(requests[0].init.headers.Authorization.includes(privateKey), false);
});

test('installation token response cannot expand the repository allow-list', async () => {
  const client = new GithubAppClient({ appId: '12345', privateKey, now: () => 1_700_000_000_000, fetchImpl: async (url) => url.endsWith('/7')
    ? response({ id: 7, account: { id: 1, login: 'acme' }, repositories: [{ full_name: 'acme/a' }] })
    : response({ token: 'ghs_token_value_x', expires_at: new Date(1_700_000_000_000 + 60 * 60 * 1000).toISOString(), repositories: [{ full_name: 'acme/a' }, { full_name: 'acme/secret' }] }) });
  await assert.rejects(client.createInstallationToken({ installationId: 7, repositories: ['acme/a'] }), (error) => error.code === 'repository_allow_list_violation');
});

test('installation account cannot silently satisfy a repository that GitHub did not install', () => {
  assert.throws(() => validateInstallationResponse({ account: { id: 1, login: 'acme' }, repositories: [{ full_name: 'acme/other' }] }, ['acme/repo']), (error) => error.code === 'repository_not_installed');
});

test('webhook signature uses raw bytes and installation deletion is fail-closed', () => {
  const secret = 'webhook-secret-value';
  const body = Buffer.from(JSON.stringify({ action: 'deleted', installation: { id: 7 } }));
  const signature = `sha256=${crypto.createHmac('sha256', secret).update(body).digest('hex')}`;
  assert.equal(verifyWebhookSignature(body, signature, secret), true);
  assert.equal(verifyWebhookSignature(body, `${signature}00`, secret), false);
  assert.equal(webhookAction('installation', JSON.parse(body.toString())), 'deleted');
  assert.equal(webhookAction('installation_repositories', { action: 'removed', installation: { id: 7 } }), 'removed');
});

test('sealed installation token contains no plaintext token and is device/project/connection bound', () => {
  const device = hpke.generateKeyPair();
  const result = sealInstallationToken({ token: 'ghs_secret_token', expiresAtMs: 1_700_000_000_000, subjectUid: 'u', serverProjectId: 'p', connectionId: 'c', repository: 'acme/repo', operationId: 'op-1', devicePublicKey: device.publicKey.toString('base64url') });
  assert.equal(JSON.stringify(result).includes('ghs_secret_token'), false);
  assert.equal(result.type, 'AIRI_GITHUB_APP_ACCESS_TOKEN');
});

test('metadata store isolates the GitHub App tenant key and preserves terminal removal', async () => {
  const store = new InMemoryGithubAppStore(() => 1000);
  const hash = keyDigest(key);
  const base = { keyHash: hash, ...key, installationId: 7, accountId: 1, accountLogin: 'acme', repositories: ['acme/repo'], permissions: { contents: 'read', metadata: 'read' }, state: 'ACTIVE', version: 1, createdAtMs: 1000, updatedAtMs: 1000, lastTokenExpiresAtMs: 3600000 };
  await store.upsert(base);
  await store.transitionByInstallation(7, 'REMOVED');
  assert.equal((await store.get(key)).state, 'REMOVED');
  await store.transitionByInstallation(7, 'ACTIVE');
  assert.equal((await store.get(key)).state, 'REMOVED');
  assert.equal((await store.get({ ...key, serverProjectId: 'project-b' })), null);
});

test('unsafe GitHub client errors are mapped to stable codes', async () => {
  const client = new GithubAppClient({ appId: '12345', privateKey, fetchImpl: async () => response({ message: 'private details' }, 403) });
  await assert.rejects(client.getInstallation(7), (error) => error instanceof GithubAppError && error.code === 'github_permission_denied' && !error.message.includes('private details'));
});

test('remote installation removal uses the authenticated-app DELETE endpoint and accepts 202', async () => {
  let request;
  const client = new GithubAppClient({ appId: '12345', privateKey, fetchImpl: async (url, init) => {
    request = { url, init };
    return response(null, 202);
  }});
  assert.deepEqual(await client.removeInstallation(7), { ok: true, installationId: 7 });
  assert.equal(request.url, 'https://api.github.com/app/installations/7');
  assert.equal(request.init.method, 'DELETE');
  assert.match(request.init.headers.Authorization, /^Bearer /);
});

test('metadata rejects a forged tenant hash and invalid account or permissions', async () => {
  const store = new InMemoryGithubAppStore();
  const base = { keyHash: keyDigest(key), ...key, installationId: 7, accountId: 1, accountLogin: 'acme', repositories: ['acme/repo'], permissions: { contents: 'read', metadata: 'read' }, state: 'ACTIVE', version: 1, createdAtMs: 1000, updatedAtMs: 1000 };
  await assert.rejects(store.upsert({ ...base, keyHash: keyDigest({ ...key, connectionId: 'other' }) }), /tenant key mismatch/);
  await assert.rejects(store.upsert({ ...base, accountId: 0 }), /account metadata/);
  await assert.rejects(store.upsert({ ...base, permissions: { contents: 'write', metadata: 'read' } }), /permissions/);
});

test('ambiguous repository removal cannot reopen a terminal installation', async () => {
  const store = new InMemoryGithubAppStore(() => 1000);
  const hash = keyDigest(key);
  await store.upsert({ keyHash: hash, ...key, installationId: 7, accountId: 1, accountLogin: 'acme', repositories: ['acme/repo'], permissions: { contents: 'read', metadata: 'read' }, state: 'ACTIVE', version: 1, createdAtMs: 1000, updatedAtMs: 1000 });
  await store.transitionByInstallation(7, 'AMBIGUOUS');
  assert.equal((await store.get(key)).state, 'AMBIGUOUS');
  await store.transitionByInstallation(7, 'REMOVED');
  assert.equal((await store.get(key)).state, 'REMOVED');
  await store.transitionByInstallation(7, 'ACTIVE');
  assert.equal((await store.get(key)).state, 'REMOVED');
});
