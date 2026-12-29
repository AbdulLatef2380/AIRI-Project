'use strict';

const { onCall, HttpsError } = require('firebase-functions/v2/https');
const { getFirestore } = require('firebase-admin/firestore');
const { createProjectMembershipRepository } = require('../membership/project-membership');
const { FirestoreWorkspaceMigrationRepository } = require('./workspace-migration');

const db = getFirestore();
const membership = createProjectMembershipRepository(db);
const repository = new FirestoreWorkspaceMigrationRepository(db);
const OPTIONS = Object.freeze({ enforceAppCheck: true, cors: false, timeoutSeconds: 30, memory: '256MiB', maxInstances: 20 });

function authUid(request) {
  const uid = request.auth && request.auth.uid;
  if (typeof uid !== 'string' || !uid) throw new HttpsError('unauthenticated', 'unauthenticated');
  if (!request.app) throw new HttpsError('failed-precondition', 'app_check_required');
  return uid;
}
function data(request) { return request.data && typeof request.data === 'object' ? request.data : {}; }
function safeError(error) {
  if (error instanceof HttpsError) throw error;
  const code = error && error.message;
  const map = {
    invalid_uid: 'invalid-argument', invalid_local_workspace: 'invalid-argument', invalid_server_project: 'invalid-argument', invalid_idempotency: 'invalid-argument', invalid_snapshot: 'invalid-argument', snapshot_hash_mismatch: 'invalid-argument', duplicate_item: 'invalid-argument', invalid_item_kind: 'invalid-argument', invalid_item_manifest: 'invalid-argument', invalid_provenance: 'invalid-argument', invalid_payload: 'invalid-argument', content_hash_mismatch: 'invalid-argument', item_manifest_mismatch: 'invalid-argument', invalid_migration: 'invalid-argument', invalid_batch: 'invalid-argument',
    workspace_not_linked: 'failed-precondition', workspace_already_linked: 'already-exists', migration_not_pending: 'failed-precondition', migration_incomplete: 'failed-precondition', migration_conflict: 'aborted', cursor_conflict: 'aborted', migration_not_found: 'not-found',
  };
  if (map[code]) throw new HttpsError(map[code], code);
  console.error('workspace_migration_failed', { code: code || 'unknown' });
  throw new HttpsError('internal', 'internal');
}
async function requireMembership(uid, projectId, action) {
  const decision = await membership.authorize({ uid, projectId, provider: 'workspace_migration', connectionId: 'workspace_migration', action });
  if (!decision) throw new HttpsError('permission-denied', 'project_membership_required');
}
function managed(handler) {
  return onCall(OPTIONS, async (request) => { try { return await handler(request); } catch (error) { return safeError(error); } });
}

exports.workspaceClaimLink = managed(async (request) => {
  const uid = authUid(request); const body = data(request);
  const serverProjectId = body.serverProjectId;
  await requireMembership(uid, serverProjectId, 'write');
  return repository.claimLink({ uid, localWorkspaceId: body.localWorkspaceId, serverProjectId, idempotencyKey: body.idempotencyKey });
});

exports.workspaceMigrationBegin = managed(async (request) => {
  const uid = authUid(request); const body = data(request);
  await requireMembership(uid, body.serverProjectId, 'write');
  return repository.begin({ uid, serverProjectId: body.serverProjectId, localWorkspaceId: body.localWorkspaceId, idempotencyKey: body.idempotencyKey, snapshotHash: body.snapshotHash, items: body.items });
});

exports.workspaceMigrationPush = managed(async (request) => {
  const uid = authUid(request); const body = data(request);
  const session = await repository.get({ uid, migrationId: body.migrationId });
  if (!session) throw new HttpsError('not-found', 'migration_not_found');
  await requireMembership(uid, session.serverProjectId, 'write');
  return repository.push({ uid, migrationId: body.migrationId, cursor: body.cursor, batchId: body.batchId, items: body.items });
});

exports.workspaceMigrationComplete = managed(async (request) => {
  const uid = authUid(request); const body = data(request);
  const session = await repository.get({ uid, migrationId: body.migrationId });
  if (!session) throw new HttpsError('not-found', 'migration_not_found');
  await requireMembership(uid, session.serverProjectId, 'write');
  return repository.complete({ uid, migrationId: body.migrationId });
});

exports.workspaceMigrationStatus = managed(async (request) => {
  const uid = authUid(request); const body = data(request);
  const session = await repository.get({ uid, migrationId: body.migrationId });
  if (!session) return null;
  await requireMembership(uid, session.serverProjectId, 'read');
  return { migrationId: session.migrationId, serverProjectId: session.serverProjectId, localWorkspaceId: session.localWorkspaceId, snapshotHash: session.snapshotHash, nextCursor: session.nextCursor, totalItems: session.manifest.length, state: session.state, updatedAtMs: session.updatedAtMs };
});
