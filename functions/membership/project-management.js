'use strict';

const crypto = require('node:crypto');
const ID = /^[A-Za-z0-9_.:-]{1,128}$/;
const ROLES = new Set(['OWNER', 'ADMIN', 'EDITOR', 'VIEWER']);
const INVITABLE_ROLES = new Set(['ADMIN', 'EDITOR', 'VIEWER']);
const STATES = new Set(['ACTIVE', 'SUSPENDED', 'DELETED']);

function invalid(value) { return typeof value !== 'string' || !value || !ID.test(value); }
function cleanName(value) { return typeof value === 'string' && value.trim().length > 0 && value.trim().length <= 120 ? value.trim() : null; }

function createProjectManagementRepository(db, options = {}) {
  if (!db || typeof db.collection !== 'function' || typeof db.runTransaction !== 'function') {
    throw new Error('management_database_required');
  }
  const now = options.now || (() => new Date());
  const id = options.id || (() => crypto.randomUUID());
  const projectRef = (projectId) => db.collection('projects').doc(projectId);
  const memberRef = (projectId, uid) => projectRef(projectId).collection('members').doc(uid);
  const inviteRef = (projectId, uid) => projectRef(projectId).collection('invites').doc(uid);

  async function actor(tx, projectId, uid) {
    if (invalid(projectId) || invalid(uid)) throw new Error('invalid_argument');
    const [projectSnap, memberSnap] = await Promise.all([tx.get(projectRef(projectId)), tx.get(memberRef(projectId, uid))]);
    if (!projectSnap.exists || !memberSnap.exists) throw new Error('not_found');
    const project = projectSnap.data() || {};
    const member = memberSnap.data() || {};
    if (project.state !== 'ACTIVE' || member.state !== 'ACTIVE' || member.uid !== uid || !ROLES.has(member.role)) {
      throw new Error('permission_denied');
    }
    return { project, member };
  }

  return {
    async createProject({ uid, name }) {
      if (invalid(uid) || !cleanName(name)) throw new Error('invalid_argument');
      const projectId = id();
      if (invalid(projectId)) throw new Error('server_id_failed');
      const ref = projectRef(projectId);
      await db.runTransaction(async (tx) => {
        const existing = await tx.get(ref);
        if (existing.exists) throw new Error('already_exists');
        const timestamp = now();
        tx.create(ref, { serverProjectId: projectId, state: 'ACTIVE', name: cleanName(name), ownerUid: uid, createdAt: timestamp, updatedAt: timestamp });
        tx.create(memberRef(projectId, uid), { uid, role: 'OWNER', state: 'ACTIVE', providers: [], createdAt: timestamp, updatedAt: timestamp });
      });
      return { serverProjectId: projectId };
    },

    async inviteMember({ actorUid, projectId, targetUid, role }) {
      if (invalid(targetUid) || !INVITABLE_ROLES.has(role)) throw new Error('invalid_argument');
      const ref = inviteRef(projectId, targetUid);
      await db.runTransaction(async (tx) => {
        const { member } = await actor(tx, projectId, actorUid);
        if (!['OWNER', 'ADMIN'].includes(member.role)) throw new Error('permission_denied');
        const [memberSnap, inviteSnap] = await Promise.all([tx.get(memberRef(projectId, targetUid)), tx.get(ref)]);
        if (memberSnap.exists && (memberSnap.data() || {}).state === 'ACTIVE') throw new Error('already_member');
        if (inviteSnap.exists && (inviteSnap.data() || {}).state === 'PENDING') throw new Error('invite_exists');
        const timestamp = now();
        tx.set(ref, { projectId, targetUid, role, state: 'PENDING', invitedBy: actorUid, createdAt: timestamp, updatedAt: timestamp });
      });
      return { state: 'PENDING', targetUid, role };
    },

    async acceptInvite({ uid, projectId }) {
      const ref = inviteRef(projectId, uid);
      await db.runTransaction(async (tx) => {
        const projectSnap = await tx.get(projectRef(projectId));
        const inviteSnap = await tx.get(ref);
        if (!projectSnap.exists || (projectSnap.data() || {}).state !== 'ACTIVE' || !inviteSnap.exists) throw new Error('not_found');
        const invite = inviteSnap.data() || {};
        if (invite.state !== 'PENDING' || invite.targetUid !== uid || !INVITABLE_ROLES.has(invite.role)) throw new Error('invite_invalid');
        const existing = await tx.get(memberRef(projectId, uid));
        if (existing.exists && (existing.data() || {}).state === 'ACTIVE') throw new Error('already_member');
        const timestamp = now();
        tx.set(memberRef(projectId, uid), { uid, role: invite.role, state: 'ACTIVE', providers: [], createdAt: timestamp, updatedAt: timestamp });
        tx.update(ref, { state: 'ACCEPTED', acceptedAt: timestamp, updatedAt: timestamp });
      });
      return { state: 'ACTIVE' };
    },

    async removeMember({ actorUid, projectId, targetUid }) {
      await db.runTransaction(async (tx) => {
        const { member } = await actor(tx, projectId, actorUid);
        if (!['OWNER', 'ADMIN'].includes(member.role)) throw new Error('permission_denied');
        const targetRef = memberRef(projectId, targetUid);
        const targetSnap = await tx.get(targetRef);
        if (!targetSnap.exists) throw new Error('not_found');
        const target = targetSnap.data() || {};
        if (target.role === 'OWNER') throw new Error('owner_transfer_required');
        if (member.role === 'ADMIN' && target.role === 'ADMIN') throw new Error('permission_denied');
        tx.update(targetRef, { state: 'REMOVED', updatedAt: now(), removedBy: actorUid });
      });
      return { state: 'REMOVED' };
    },

    async updateMemberRole({ actorUid, projectId, targetUid, role }) {
      if (!INVITABLE_ROLES.has(role)) throw new Error('invalid_argument');
      await db.runTransaction(async (tx) => {
        const { member } = await actor(tx, projectId, actorUid);
        if (member.role !== 'OWNER') throw new Error('permission_denied');
        const ref = memberRef(projectId, targetUid);
        const snap = await tx.get(ref);
        if (!snap.exists || (snap.data() || {}).state !== 'ACTIVE') throw new Error('not_found');
        tx.update(ref, { role, updatedAt: now() });
      });
      return { role };
    },

    async transferOwnership({ actorUid, projectId, targetUid }) {
      if (actorUid === targetUid) throw new Error('invalid_argument');
      await db.runTransaction(async (tx) => {
        const { member: owner } = await actor(tx, projectId, actorUid);
        if (owner.role !== 'OWNER') throw new Error('permission_denied');
        const targetRef = memberRef(projectId, targetUid);
        const targetSnap = await tx.get(targetRef);
        if (!targetSnap.exists || (targetSnap.data() || {}).state !== 'ACTIVE') throw new Error('not_found');
        tx.update(memberRef(projectId, actorUid), { role: 'ADMIN', updatedAt: now() });
        tx.update(targetRef, { role: 'OWNER', updatedAt: now() });
        tx.update(projectRef(projectId), { ownerUid: targetUid, updatedAt: now() });
      });
      return { ownerUid: targetUid };
    },

    async setProjectState({ actorUid, projectId, state }) {
      if (!STATES.has(state) || state === 'ACTIVE') throw new Error('invalid_argument');
      await db.runTransaction(async (tx) => {
        if (invalid(projectId) || invalid(actorUid)) throw new Error('invalid_argument');
        const [projectSnap, memberSnap] = await Promise.all([tx.get(projectRef(projectId)), tx.get(memberRef(projectId, actorUid))]);
        if (!projectSnap.exists || !memberSnap.exists) throw new Error('not_found');
        const project = projectSnap.data() || {};
        const member = memberSnap.data() || {};
        if (project.state === 'DELETED' || member.state !== 'ACTIVE' || member.role !== 'OWNER') throw new Error('permission_denied');
        tx.update(projectRef(projectId), { state, updatedAt: now() });
      });
      return { state };
    },
  };
}

module.exports = { createProjectManagementRepository };
