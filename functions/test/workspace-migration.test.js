'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { InMemoryWorkspaceMigrationRepository, manifestHash, hash } = require('../migration/workspace-migration');

const payload = { name: 'report.txt', bytes: 'safe-content' };
const item = {
  kind: 'FILE', id: 'file-1', contentHash: hash(payload), updatedAtMs: 100,
  sourceScope: 'LOCAL_WORKSPACE', provenance: { source: 'LOCAL_WORKSPACE', sourceId: 'file-1' }, payload,
};
const manifest = [{ kind: item.kind, id: item.id, contentHash: item.contentHash, updatedAtMs: item.updatedAtMs }];

async function started(repo, suffix = 'one') {
  await repo.claimLink({ uid: 'user-a', localWorkspaceId: 'local-a', serverProjectId: 'project-a', idempotencyKey: `link-${suffix}` });
  return repo.begin({ uid: 'user-a', localWorkspaceId: 'local-a', serverProjectId: 'project-a', idempotencyKey: `migration-${suffix}`, snapshotHash: manifestHash(manifest), items: manifest });
}

test('claim/link never treats a local workspace id as a server tenant and is idempotent', async () => {
  const repo = new InMemoryWorkspaceMigrationRepository(() => 1000);
  const first = await repo.claimLink({ uid: 'user-a', localWorkspaceId: 'local-a', serverProjectId: 'project-a', idempotencyKey: 'link-1' });
  assert.deepEqual(await repo.claimLink({ uid: 'user-a', localWorkspaceId: 'local-a', serverProjectId: 'project-a', idempotencyKey: 'link-2' }), first);
  await assert.rejects(repo.claimLink({ uid: 'user-a', localWorkspaceId: 'local-a', serverProjectId: 'project-b', idempotencyKey: 'link-3' }), /workspace_already_linked/);
});

test('snapshot hash, provenance and content hash are verified before writing', async () => {
  const repo = new InMemoryWorkspaceMigrationRepository();
  await repo.claimLink({ uid: 'user-a', localWorkspaceId: 'local-a', serverProjectId: 'project-a', idempotencyKey: 'link-hash' });
  await assert.rejects(repo.begin({ uid: 'user-a', localWorkspaceId: 'local-a', serverProjectId: 'project-a', idempotencyKey: 'bad', snapshotHash: '0'.repeat(64), items: manifest }), /snapshot_hash_mismatch/);
  const session = await started(repo, 'hash');
  await assert.rejects(repo.push({ uid: 'user-a', migrationId: session.migrationId, cursor: 0, batchId: 'b1', items: [{ ...item, contentHash: 'f'.repeat(64) }] }), /item_manifest_mismatch/);
});

test('push is resumable and retrying the same batch does not duplicate it', async () => {
  const repo = new InMemoryWorkspaceMigrationRepository();
  const session = await started(repo, 'resume');
  const first = await repo.push({ uid: 'user-a', migrationId: session.migrationId, cursor: 0, batchId: 'batch-1', items: [item] });
  assert.equal(first.nextCursor, 1);
  assert.deepEqual(await repo.push({ uid: 'user-a', migrationId: session.migrationId, cursor: 0, batchId: 'batch-1', items: [item] }), first);
  await assert.rejects(repo.push({ uid: 'user-a', migrationId: session.migrationId, cursor: 0, batchId: 'batch-2', items: [item] }), /cursor_conflict/);
  assert.deepEqual(await repo.complete({ uid: 'user-a', migrationId: session.migrationId }), { migrationId: session.migrationId, state: 'COMPLETED', snapshotHash: session.snapshotHash });
});

test('wrong user cannot read or complete another user migration', async () => {
  const repo = new InMemoryWorkspaceMigrationRepository();
  const session = await started(repo, 'isolation');
  assert.equal(await repo.get({ uid: 'user-b', migrationId: session.migrationId }), null);
  await assert.rejects(repo.complete({ uid: 'user-b', migrationId: session.migrationId }), /migration_not_found/);
});

test('same item changed after snapshot becomes a conflict and never overwrites cloud state', async () => {
  const repo = new InMemoryWorkspaceMigrationRepository();
  const session = await started(repo, 'conflict');
  await repo.push({ uid: 'user-a', migrationId: session.migrationId, cursor: 0, batchId: 'batch-1', items: [item] });
  const next = await started(repo, 'conflict-2');
  const changedPayload = { ...payload, bytes: 'changed' };
  const changed = { ...item, payload: changedPayload, contentHash: hash(changedPayload) };
  const changedManifest = [{ kind: changed.kind, id: changed.id, contentHash: changed.contentHash, updatedAtMs: changed.updatedAtMs }];
  const changedSession = await repo.begin({ uid: 'user-a', localWorkspaceId: 'local-a', serverProjectId: 'project-a', idempotencyKey: 'migration-conflict-3', snapshotHash: manifestHash(changedManifest), items: changedManifest });
  await assert.rejects(repo.push({ uid: 'user-a', migrationId: changedSession.migrationId, cursor: 0, batchId: 'batch-2', items: [changed] }), /migration_conflict/);
  assert.equal((await repo.get({ uid: 'user-a', migrationId: changedSession.migrationId })).state, 'CONFLICT');
});

test('empty snapshot can complete without deleting local data implicitly', async () => {
  const repo = new InMemoryWorkspaceMigrationRepository();
  await repo.claimLink({ uid: 'user-a', localWorkspaceId: 'empty', serverProjectId: 'project-a', idempotencyKey: 'link-empty' });
  const session = await repo.begin({ uid: 'user-a', localWorkspaceId: 'empty', serverProjectId: 'project-a', idempotencyKey: 'migration-empty', snapshotHash: manifestHash([]), items: [] });
  assert.deepEqual(await repo.complete({ uid: 'user-a', migrationId: session.migrationId }), { migrationId: session.migrationId, state: 'COMPLETED', snapshotHash: manifestHash([]) });
});
