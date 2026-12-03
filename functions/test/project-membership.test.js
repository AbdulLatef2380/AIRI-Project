'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { createProjectMembershipRepository } = require('../membership/project-membership');

function snap(data) {
  return { exists: data !== undefined, data: () => data };
}

function fakeDb({ project, members = {} } = {}) {
  return {
    collection(name) {
      assert.equal(name, 'projects');
      return {
        doc(projectId) {
          if (projectId !== 'project-a') {
            return {
              async get() { return snap(undefined); },
              collection() { return { doc() { return { async get() { return snap(undefined); } }; } }; },
            };
          }
          return {
            async get() { return snap(project); },
            collection(collectionName) {
              assert.equal(collectionName, 'members');
              return { doc(uid) { return { async get() { return snap(members[uid]); } }; } };
            },
          };
        },
      };
    },
  };
}

const activeMember = { uid: 'user-a', state: 'ACTIVE', role: 'EDITOR', providers: ['box'] };
const request = { uid: 'user-a', projectId: 'project-a', provider: 'box', connectionId: 'box', action: 'read' };

test('membership requires an existing ACTIVE project and member', async () => {
  const repository = createProjectMembershipRepository(fakeDb({ project: { state: 'ACTIVE' }, members: { 'user-a': activeMember } }));
  assert.deepEqual(await repository.authorize(request), {
    serverProjectId: 'project-a', projectId: 'project-a', uid: 'user-a', role: 'EDITOR', provider: 'box', connectionId: 'box',
  });
});

test('suspended or deleted projects fail closed even with an active member', async () => {
  for (const state of ['SUSPENDED', 'DELETED']) {
    const repository = createProjectMembershipRepository(fakeDb({ project: { state }, members: { 'user-a': activeMember } }));
    assert.equal(await repository.authorize(request), null);
  }
});

test('cross-project and provider policy checks deny access', async () => {
  const repository = createProjectMembershipRepository(fakeDb({ project: { state: 'ACTIVE' }, members: { 'user-a': activeMember } }));
  assert.equal(await repository.authorize({ ...request, projectId: 'project-b' }), null);
  assert.equal(await repository.authorize({ ...request, provider: 'github' }), null);
  assert.deepEqual(await repository.authorize({ ...request, action: 'write' }), {
    serverProjectId: 'project-a', projectId: 'project-a', uid: 'user-a', role: 'EDITOR', provider: 'box', connectionId: 'box',
  });
});

test('delete is independent from write and requires an explicit grant', async () => {
  const repository = createProjectMembershipRepository(fakeDb({ project: { state: 'ACTIVE' }, members: { 'user-a': activeMember } }));
  assert.equal(await repository.authorize({ ...request, action: 'delete' }), null);
  const granted = createProjectMembershipRepository(fakeDb({
    project: { state: 'ACTIVE' },
    members: { 'user-a': { ...activeMember, permissions: ['read', 'write', 'delete'] } },
  }));
  assert.deepEqual(await granted.authorize({ ...request, action: 'delete' }), {
    serverProjectId: 'project-a', projectId: 'project-a', uid: 'user-a', role: 'EDITOR', provider: 'box', connectionId: 'box',
  });
});

test('malformed membership data fails closed without leaking database errors', async () => {
  const repository = createProjectMembershipRepository(fakeDb({ project: { state: 'ACTIVE' }, members: { 'user-a': { uid: 'user-a', state: 'ACTIVE', role: 'EDITOR', providers: 'box' } } }));
  assert.equal(await repository.authorize(request), null);
});
