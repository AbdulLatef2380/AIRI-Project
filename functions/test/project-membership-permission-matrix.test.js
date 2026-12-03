'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { createProjectMembershipRepository } = require('../membership/project-membership');

const actions = ['read', 'write', 'delete'];
const request = {
  uid: 'user-a',
  projectId: 'project-a',
  provider: 'box',
  connectionId: 'connection-a',
};

function fakeDb(permissions) {
  const member = {
    uid: request.uid,
    state: 'ACTIVE',
    role: 'EDITOR',
    providers: ['box'],
  };
  if (permissions !== undefined) member.permissions = permissions;

  return {
    collection(name) {
      assert.equal(name, 'projects');
      return {
        doc(projectId) {
          assert.equal(projectId, request.projectId);
          return {
            async get() { return { exists: true, data: () => ({ state: 'ACTIVE' }) }; },
            collection(collectionName) {
              assert.equal(collectionName, 'members');
              return {
                doc(uid) {
                  assert.equal(uid, request.uid);
                  return { async get() { return { exists: true, data: () => member }; } };
                },
              };
            },
          };
        },
      };
    },
  };
}

const grantSets = [
  [],
  ['read'],
  ['write'],
  ['delete'],
  ['read', 'write'],
  ['read', 'delete'],
  ['write', 'delete'],
  ['read', 'write', 'delete'],
];

for (const grants of grantSets) {
  for (const action of actions) {
    test(`explicit grants ${JSON.stringify(grants)} ${grants.includes(action) ? 'allow' : 'deny'} ${action}`, async () => {
      const repository = createProjectMembershipRepository(fakeDb(grants));
      const decision = await repository.authorize({ ...request, action });
      assert.equal(decision !== null, grants.includes(action));
      if (grants.includes(action)) {
        assert.equal(decision.uid, request.uid);
        assert.equal(decision.projectId, request.projectId);
      }
    });
  }
}

test('legacy records without explicit grants retain the documented role defaults, never delete', async () => {
  const defaults = [
    { role: 'OWNER', allows: ['read', 'write'] },
    { role: 'ADMIN', allows: ['read', 'write'] },
    { role: 'EDITOR', allows: ['read', 'write'] },
    { role: 'VIEWER', allows: ['read'] },
  ];

  for (const { role, allows } of defaults) {
    const db = fakeDb(undefined);
    const repository = createProjectMembershipRepository({
      collection: (name) => {
        const projects = db.collection(name);
        return {
          doc: (projectId) => {
            const project = projects.doc(projectId);
            return {
              get: () => project.get(),
              collection: (collectionName) => ({
                doc: (uid) => ({
                  get: async () => {
                    const snap = await project.collection(collectionName).doc(uid).get();
                    const member = snap.data();
                    return { exists: snap.exists, data: () => ({ ...member, role }) };
                  },
                }),
              }),
            };
          },
        };
      },
    });

    for (const action of actions) {
      const decision = await repository.authorize({ ...request, action });
      assert.equal(decision !== null, allows.includes(action), `${role} ${action}`);
    }
  }
});

test('undefined airi_only grant fails closed and does not imply read, write, or delete', async () => {
  const repository = createProjectMembershipRepository(fakeDb(['airi_only']));
  for (const action of actions) {
    assert.equal(await repository.authorize({ ...request, action }), null, `airi_only must not imply ${action}`);
  }
});
