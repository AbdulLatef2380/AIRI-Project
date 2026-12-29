'use strict';

const { onCall, onRequest, HttpsError } = require('firebase-functions/v2/https');
const { defineSecret, defineString } = require('firebase-functions/params');
const { getFirestore } = require('firebase-admin/firestore');
const { createProjectMembershipRepository } = require('./membership/project-membership');
const { GithubAppClient, GithubAppError, sealInstallationToken, selection, webhookAction, verifyWebhookSignature } = require('./broker/github-app');
const { FirestoreGithubAppStore, keyDigest } = require('./broker/github-app-store');

const GITHUB_APP_ID = defineString('GITHUB_APP_ID');
const GITHUB_APP_PRIVATE_KEY = defineSecret('GITHUB_APP_PRIVATE_KEY');
const GITHUB_APP_WEBHOOK_SECRET = defineSecret('GITHUB_APP_WEBHOOK_SECRET');
const db = getFirestore();
const membership = createProjectMembershipRepository(db);
const store = new FirestoreGithubAppStore(db);

const OPTIONS = Object.freeze({
  cors: false,
  enforceAppCheck: true,
  secrets: [GITHUB_APP_PRIVATE_KEY],
  timeoutSeconds: 30,
  memory: '256MiB',
  maxInstances: 20,
});
const WEBHOOK_OPTIONS = Object.freeze({
  secrets: [GITHUB_APP_WEBHOOK_SECRET],
  timeoutSeconds: 30,
  memory: '256MiB',
  maxInstances: 20,
});

function input(request) { return request.data && typeof request.data === 'object' ? request.data : {}; }
function uidOf(request) {
  const uid = request.auth && request.auth.uid;
  if (typeof uid !== 'string' || uid.length === 0) throw new HttpsError('unauthenticated', 'Sign in first');
  if (!request.app) throw new HttpsError('failed-precondition', 'App Check is required');
  return uid;
}
function value(value, name, max = 128) {
  if (typeof value !== 'string' || value.length === 0 || value.length > max || /[\\/\s]/.test(value)) throw new HttpsError('invalid-argument', `${name} is invalid`);
  return value;
}
function key(data, uid) {
  return { subjectUid: uid, serverProjectId: value(data.serverProjectId, 'serverProjectId'), connectionId: value(data.connectionId, 'connectionId') };
}
async function authorize(uid, projectId, action) {
  const decision = await membership.authorize({ uid, projectId, provider: 'github_app', connectionId: 'github_app', action });
  if (!decision) throw new HttpsError('permission-denied', 'Project membership is required');
  return decision;
}
function client() {
  const privateKey = GITHUB_APP_PRIVATE_KEY.value();
  if (typeof privateKey !== 'string' || privateKey.length === 0) throw new HttpsError('failed-precondition', 'GitHub App is not configured');
  return new GithubAppClient({ appId: GITHUB_APP_ID.value(), privateKey });
}
function publicStatus(record) {
  if (!record) return null;
  return {
    providerId: 'github_app',
    connectionId: record.connectionId,
    state: record.state,
    accountId: record.accountId,
    accountLogin: record.accountLogin,
    repositories: [...record.repositories],
    permissions: { ...record.permissions },
    version: record.version,
    createdAtMs: record.createdAtMs,
    updatedAtMs: record.updatedAtMs,
    ...(record.lastTokenExpiresAtMs === undefined ? {} : { lastTokenExpiresAtMs: record.lastTokenExpiresAtMs }),
  };
}
function mapError(error) {
  if (error instanceof HttpsError) throw error;
  if (error instanceof GithubAppError) {
    const code = {
      invalid_argument: 'invalid-argument', invalid_installation: 'invalid-argument', invalid_repository: 'invalid-argument', invalid_repository_selection: 'invalid-argument', invalid_permissions: 'invalid-argument',
      app_misconfigured: 'failed-precondition', device_binding_required: 'failed-precondition', installation_unavailable: 'failed-precondition', repository_not_installed: 'failed-precondition', repository_allow_list_violation: 'failed-precondition',
      github_permission_denied: 'permission-denied', github_unavailable: 'unavailable', github_response_malformed: 'failed-precondition', github_request_rejected: 'failed-precondition', ambiguous_operation: 'aborted', github_metadata_conflict: 'aborted',
    }[error.code] || 'failed-precondition';
    throw new HttpsError(code, error.code);
  }
  console.error('github_app_callable_failed', { code: error && error.code });
  throw new HttpsError('internal', 'internal');
}
function managed(handler, options = {}) {
  return onCall({ ...OPTIONS, ...options }, async (request) => {
    try { return await handler(request); } catch (error) { return mapError(error); }
  });
}

exports.githubAppConnect = managed(async (request) => {
  const uid = uidOf(request); const data = input(request); const connectionKey = key(data, uid);
  await authorize(uid, connectionKey.serverProjectId, 'write');
  const chosen = selection({ installationId: data.installationId, repositories: data.repositories, permissions: data.permissions });
  const operationId = value(data.operationId, 'operationId');
  const devicePublicKey = value(data.devicePublicKey, 'devicePublicKey', 4096);
  const github = client();
  const result = await github.createInstallationToken(chosen);
  const now = Date.now();
  const existing = await store.get(connectionKey);
  try {
    await store.upsert({
      keyHash: keyDigest(connectionKey), ...connectionKey, installationId: chosen.installationId,
      accountId: result.installation.accountId, accountLogin: result.installation.accountLogin,
      repositories: chosen.repositories, permissions: chosen.permissions, state: 'ACTIVE', version: existing ? existing.version + 1 : 1,
      createdAtMs: existing ? existing.createdAtMs : now, updatedAtMs: now,
      lastTokenExpiresAtMs: result.expiresAtMs,
    });
  } catch (error) {
    await github.revokeInstallationToken(result.token).catch(() => { throw new GithubAppError('ambiguous_operation', 'GitHub operation could not be reconciled'); });
    throw error;
  }
  try {
    return sealInstallationToken({ token: result.token, expiresAtMs: result.expiresAtMs, subjectUid: uid, serverProjectId: connectionKey.serverProjectId, connectionId: connectionKey.connectionId, repository: chosen.repositories.join(','), operationId, devicePublicKey });
  } catch (error) {
    await github.revokeInstallationToken(result.token).catch(() => { throw new GithubAppError('ambiguous_operation', 'GitHub operation could not be reconciled'); });
    throw error;
  }
});

exports.githubAppRefresh = managed(async (request) => {
  const uid = uidOf(request); const data = input(request); const connectionKey = key(data, uid);
  await authorize(uid, connectionKey.serverProjectId, 'read');
  const existing = await store.get(connectionKey);
  if (!existing || existing.state !== 'ACTIVE') throw new HttpsError('failed-precondition', 'GitHub App connection is not active');
  const chosen = selection({ installationId: existing.installationId, repositories: existing.repositories, permissions: existing.permissions });
  const operationId = value(data.operationId, 'operationId');
  const devicePublicKey = value(data.devicePublicKey, 'devicePublicKey', 4096);
  const github = client();
  const result = await github.createInstallationToken(chosen);
  try {
    await github.health(result.token);
    await store.upsert({ ...existing, state: 'ACTIVE', version: existing.version + 1, updatedAtMs: Date.now(), lastTokenExpiresAtMs: result.expiresAtMs });
    return sealInstallationToken({ token: result.token, expiresAtMs: result.expiresAtMs, subjectUid: uid, serverProjectId: connectionKey.serverProjectId, connectionId: connectionKey.connectionId, repository: chosen.repositories.join(','), operationId, devicePublicKey });
  } catch (error) {
    await github.revokeInstallationToken(result.token).catch(() => { throw new GithubAppError('ambiguous_operation', 'GitHub operation could not be reconciled'); });
    throw error;
  }
});

exports.githubAppStatus = managed(async (request) => {
  const uid = uidOf(request); const data = input(request); const connectionKey = key(data, uid);
  await authorize(uid, connectionKey.serverProjectId, 'read');
  return publicStatus(await store.get(connectionKey));
});

exports.githubAppRevoke = managed(async (request) => {
  const uid = uidOf(request); const data = input(request); const connectionKey = key(data, uid);
  await authorize(uid, connectionKey.serverProjectId, 'delete');
  const existing = await store.get(connectionKey);
  if (!existing) return { ok: true, state: 'REVOKED', alreadyRevoked: true };
  await store.upsert({ ...existing, state: 'REVOKED', version: existing.version + 1, updatedAtMs: Date.now() });
  // GitHub App installations are revoked from GitHub's installation settings. We never
  // accept a plaintext installation token from the client, so local use is denied now and
  // the next webhook/health check reconciles remote removal.
  return { ok: true, state: 'REVOKED', remoteAction: 'github_installation_settings_required' };
});

exports.githubAppRemoveInstallation = managed(async (request) => {
  const uid = uidOf(request); const data = input(request); const connectionKey = key(data, uid);
  const decision = await authorize(uid, connectionKey.serverProjectId, 'delete');
  if (!decision || decision.role !== 'OWNER' || data.confirmInstallationRemoval !== true) {
    throw new HttpsError('failed-precondition', 'Explicit owner confirmation is required to remove a GitHub installation');
  }
  const existing = await store.get(connectionKey);
  if (!existing) return { ok: true, state: 'REMOVED', alreadyRemoved: true };
  const linked = await store.listByInstallation(existing.installationId);
  if (linked.some((row) => row.state === 'ACTIVE' && row.keyHash !== existing.keyHash)) {
    throw new HttpsError('failed-precondition', 'GitHub installation is shared by another active connection');
  }
  const github = client();
  await github.removeInstallation(existing.installationId);
  try {
    await store.transitionByInstallation(existing.installationId, 'REMOVED');
  } catch (_) {
    throw new GithubAppError('ambiguous_operation', 'GitHub installation removal requires reconciliation');
  }
  return { ok: true, state: 'REMOVED' };
});

exports.githubAppWebhook = onRequest(WEBHOOK_OPTIONS, async (request, response) => {
  const signature = request.get('x-hub-signature-256');
  const event = request.get('x-github-event');
  const rawBody = request.rawBody;
  if (!verifyWebhookSignature(rawBody, signature, GITHUB_APP_WEBHOOK_SECRET.value())) {
    console.warn('github_webhook_invalid_signature', { ip: request.ip });
    return response.status(401).json({ error: 'invalid_signature' });
  }
  if (typeof event !== 'string' || !['installation', 'installation_repositories'].includes(event)) return response.status(202).json({ ok: true, ignored: true });
  let payload;
  try { payload = typeof rawBody === 'string' ? JSON.parse(rawBody) : JSON.parse(rawBody.toString('utf8')); } catch (_) { return response.status(400).json({ error: 'invalid_payload' }); }
  const action = webhookAction(event, payload);
  const installationId = payload && payload.installation && payload.installation.id;
  if (!action || !Number.isInteger(installationId) || installationId < 1) return response.status(202).json({ ok: true, ignored: true });
  const state = action === 'deleted' ? 'REMOVED' : action === 'suspend' ? 'SUSPENDED' : action === 'removed' ? 'AMBIGUOUS' : 'ACTIVE';
  await store.transitionByInstallation(installationId, state);
  return response.status(204).send();
});
