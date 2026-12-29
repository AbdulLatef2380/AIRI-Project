'use strict';

const { onCall, HttpsError } = require('firebase-functions/v2/https');
const { getFirestore } = require('firebase-admin/firestore');
const { createProjectManagementRepository } = require('./project-management');

const repo = createProjectManagementRepository(getFirestore());
const MESSAGE = {
  invalid_argument: 'invalid_argument',
  unauthenticated: 'unauthenticated',
  permission_denied: 'permission_denied',
  not_found: 'not_found',
  already_exists: 'already_exists',
  already_member: 'already_member',
  invite_exists: 'invite_exists',
  invite_invalid: 'invite_invalid',
  owner_transfer_required: 'owner_transfer_required',
  server_id_failed: 'internal',
};

function authUid(request) {
  const uid = request.auth && request.auth.uid;
  if (typeof uid !== 'string' || !uid) throw new HttpsError('unauthenticated', MESSAGE.unauthenticated);
  return uid;
}
function data(request) { return request.data && typeof request.data === 'object' ? request.data : {}; }
function fail(error) {
  const key = error && error.message;
  if (key === 'invalid_argument') throw new HttpsError('invalid-argument', MESSAGE.invalid_argument);
  if (key === 'permission_denied') throw new HttpsError('permission-denied', MESSAGE.permission_denied);
  if (key === 'not_found') throw new HttpsError('not-found', MESSAGE.not_found);
  if (key === 'already_exists' || key === 'already_member' || key === 'invite_exists') throw new HttpsError('already-exists', MESSAGE[key]);
  if (key === 'invite_invalid' || key === 'owner_transfer_required') throw new HttpsError('failed-precondition', MESSAGE[key]);
  console.error('project_membership_operation_failed', { code: key || 'unknown' });
  throw new HttpsError('internal', 'internal');
}
function managed(handler) {
  return onCall({ enforceAppCheck: true, cors: false }, async (request) => {
    try { return await handler(request); } catch (error) { return fail(error); }
  });
}

exports.createProject = managed(async (request) => repo.createProject({ uid: authUid(request), name: data(request).name }));
exports.inviteProjectMember = managed(async (request) => repo.inviteMember({
  actorUid: authUid(request), projectId: data(request).serverProjectId, targetUid: data(request).targetUid, role: data(request).role, permissions: data(request).permissions,
}));
exports.acceptProjectInvite = managed(async (request) => repo.acceptInvite({ uid: authUid(request), projectId: data(request).serverProjectId }));
exports.removeProjectMember = managed(async (request) => repo.removeMember({
  actorUid: authUid(request), projectId: data(request).serverProjectId, targetUid: data(request).targetUid,
}));
exports.updateProjectMemberRole = managed(async (request) => repo.updateMemberRole({
  actorUid: authUid(request), projectId: data(request).serverProjectId, targetUid: data(request).targetUid, role: data(request).role,
}));
exports.updateProjectMemberPermissions = managed(async (request) => repo.updateMemberPermissions({
  actorUid: authUid(request), projectId: data(request).serverProjectId, targetUid: data(request).targetUid, permissions: data(request).permissions,
}));
exports.transferProjectOwnership = managed(async (request) => repo.transferOwnership({
  actorUid: authUid(request), projectId: data(request).serverProjectId, targetUid: data(request).targetUid,
}));
exports.setProjectState = managed(async (request) => repo.setProjectState({
  actorUid: authUid(request), projectId: data(request).serverProjectId, state: data(request).state,
}));
