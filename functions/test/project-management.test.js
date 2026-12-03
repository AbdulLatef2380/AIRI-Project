'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { createProjectManagementRepository } = require('../membership/project-management');

function fakeDb(seed = {}) {
  const data = new Map(Object.entries(seed));
  const ref = (path) => ({ path, collection(name) { return ref(`${path}/${name}`); }, doc(id) { return ref(`${path}/${id}`); } });
  const read = (r) => { const value = data.get(r.path); return { exists: value !== undefined, data: () => value && { ...value } }; };
  return {
    collection(name) { return ref(name); },
    async runTransaction(callback) {
      const tx = {
        async get(r) { return read(r); },
        create(r, value) { if (data.has(r.path)) throw new Error('already_exists'); data.set(r.path, { ...value }); },
        set(r, value) { data.set(r.path, { ...value }); },
        update(r, value) { if (!data.has(r.path)) throw new Error('not_found'); data.set(r.path, { ...data.get(r.path), ...value }); },
      };
      return callback(tx);
    },
    value(path) { return data.get(path); },
  };
}

function seedProject() {
  return {
    'projects/p1': { serverProjectId: 'p1', state: 'ACTIVE', ownerUid: 'owner' },
    'projects/p1/members/owner': { uid: 'owner', role: 'OWNER', state: 'ACTIVE', providers: [] },
  };
}

test('createProject issues a server id and creates exactly one owner', async () => {
  const db = fakeDb();
  const repo = createProjectManagementRepository(db, { id: () => 'p-created', now: () => 't1' });
  assert.deepEqual(await repo.createProject({ uid: 'owner', name: 'Workspace' }), { serverProjectId: 'p-created' });
  assert.equal(db.value('projects/p-created').ownerUid, 'owner');
  assert.equal(db.value('projects/p-created/members/owner').role, 'OWNER');
});

test('invite is CAS-like and duplicate pending invites are rejected', async () => {
  const db = fakeDb(seedProject());
  const repo = createProjectManagementRepository(db, { now: () => 't1' });
  await repo.inviteMember({ actorUid: 'owner', projectId: 'p1', targetUid: 'member', role: 'EDITOR' });
  await assert.rejects(() => repo.inviteMember({ actorUid: 'owner', projectId: 'p1', targetUid: 'member', role: 'VIEWER' }), /invite_exists/);
  await repo.acceptInvite({ uid: 'member', projectId: 'p1' });
  assert.equal(db.value('projects/p1/members/member').role, 'EDITOR');
  await assert.rejects(() => repo.acceptInvite({ uid: 'member', projectId: 'p1' }), /invite_invalid|not_found/);
});

test('owner transfer is explicit and preserves one owner', async () => {
  const db = fakeDb({ ...seedProject(), 'projects/p1/members/member': { uid: 'member', role: 'EDITOR', state: 'ACTIVE', providers: [] } });
  const repo = createProjectManagementRepository(db, { now: () => 't1' });
  await repo.transferOwnership({ actorUid: 'owner', projectId: 'p1', targetUid: 'member' });
  assert.equal(db.value('projects/p1/members/owner').role, 'ADMIN');
  assert.equal(db.value('projects/p1/members/member').role, 'OWNER');
  assert.equal(db.value('projects/p1').ownerUid, 'member');
  await assert.rejects(() => repo.transferOwnership({ actorUid: 'owner', projectId: 'p1', targetUid: 'member' }), /permission_denied/);
});

test('removal, role changes, suspension and deletion are server-authorized', async () => {
  const db = fakeDb({ ...seedProject(), 'projects/p1/members/member': { uid: 'member', role: 'EDITOR', state: 'ACTIVE', providers: [] } });
  const repo = createProjectManagementRepository(db, { now: () => 't1' });
  await repo.updateMemberRole({ actorUid: 'owner', projectId: 'p1', targetUid: 'member', role: 'VIEWER' });
  assert.equal(db.value('projects/p1/members/member').role, 'VIEWER');
  await repo.removeMember({ actorUid: 'owner', projectId: 'p1', targetUid: 'member' });
  assert.equal(db.value('projects/p1/members/member').state, 'REMOVED');
  await repo.setProjectState({ actorUid: 'owner', projectId: 'p1', state: 'SUSPENDED' });
  assert.equal(db.value('projects/p1').state, 'SUSPENDED');
  await repo.setProjectState({ actorUid: 'owner', projectId: 'p1', state: 'DELETED' });
  assert.equal(db.value('projects/p1').state, 'DELETED');
  await assert.rejects(() => repo.setProjectState({ actorUid: 'owner', projectId: 'p1', state: 'SUSPENDED' }), /permission_denied/);
});

test('malformed or client-selected owner roles are rejected', async () => {
  const db = fakeDb(seedProject());
  const repo = createProjectManagementRepository(db);
  await assert.rejects(() => repo.inviteMember({ actorUid: 'owner', projectId: 'p1', targetUid: 'new', role: 'OWNER' }), /invalid_argument/);
  await assert.rejects(() => repo.updateMemberRole({ actorUid: 'owner', projectId: 'p1', targetUid: 'new', role: 'OWNER' }), /invalid_argument/);
  await assert.rejects(() => repo.createProject({ uid: 'bad/id', name: 'X' }), /invalid_argument/);
});
