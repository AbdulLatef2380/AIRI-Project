'use strict';

const crypto = require('node:crypto');

const LINK_COLLECTION = 'workspaceLinks';
const MIGRATION_COLLECTION = 'workspaceMigrations';
const ITEM_COLLECTION = 'workspaceMigrationItems';
const KINDS = new Set(['FILE', 'TASK', 'MEMORY']);
const SOURCE_SCOPES = new Set(['LOCAL_WORKSPACE']);
const STATES = new Set(['PENDING', 'COMPLETED', 'CONFLICT', 'FAILED']);
const ID = /^[A-Za-z0-9_.:-]{1,160}$/;
const HASH = /^[a-f0-9]{64}$/;
const MAX_ITEMS = 5000;
const MAX_BATCH = 100;
const MAX_PAYLOAD_BYTES = 512 * 1024;

function clone(value) { return value == null ? value : structuredClone(value); }
function safeId(value, name) {
  if (typeof value !== 'string' || !ID.test(value)) throw new Error(`invalid_${name}`);
  return value;
}
function canonicalize(value) {
  if (Array.isArray(value)) return value.map(canonicalize);
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.keys(value).sort().map((key) => [key, canonicalize(value[key])]));
  }
  return value;
}
function hash(value) {
  return crypto.createHash('sha256').update(Buffer.from(JSON.stringify(canonicalize(value)), 'utf8')).digest('hex');
}
function itemKey(kind, id) { return `${kind}:${id}`; }
function manifestHash(items) {
  return hash(items.map((item) => ({ kind: item.kind, id: item.id, contentHash: item.contentHash, updatedAtMs: item.updatedAtMs })));
}
function validateManifest(items, snapshotHash) {
  if (!Array.isArray(items) || items.length > MAX_ITEMS) throw new Error('invalid_snapshot');
  const seen = new Set();
  const clean = items.map((item) => {
    if (!item || !KINDS.has(item.kind)) throw new Error('invalid_item_kind');
    safeId(item.id, 'item_id');
    if (!HASH.test(item.contentHash) || !Number.isFinite(item.updatedAtMs)) throw new Error('invalid_item_manifest');
    const key = itemKey(item.kind, item.id);
    if (seen.has(key)) throw new Error('duplicate_item');
    seen.add(key);
    return { kind: item.kind, id: item.id, contentHash: item.contentHash, updatedAtMs: item.updatedAtMs };
  });
  if (!HASH.test(snapshotHash) || manifestHash(clean) !== snapshotHash) throw new Error('snapshot_hash_mismatch');
  return clean;
}
function validatePayload(item, manifestItem) {
  if (!item || item.kind !== manifestItem.kind || item.id !== manifestItem.id || item.contentHash !== manifestItem.contentHash) throw new Error('item_manifest_mismatch');
  if (!SOURCE_SCOPES.has(item.sourceScope) || !item.provenance || typeof item.provenance !== 'object' || Array.isArray(item.provenance)) throw new Error('invalid_provenance');
  if (item.provenance.source !== 'LOCAL_WORKSPACE' || item.provenance.sourceId !== item.id) throw new Error('invalid_provenance');
  if (typeof item.payload !== 'object' || item.payload === null || Array.isArray(item.payload)) throw new Error('invalid_payload');
  const bytes = Buffer.byteLength(JSON.stringify(item.payload), 'utf8');
  if (bytes > MAX_PAYLOAD_BYTES || hash(item.payload) !== item.contentHash) throw new Error('content_hash_mismatch');
  return {
    kind: item.kind, id: item.id, contentHash: item.contentHash, updatedAtMs: manifestItem.updatedAtMs,
    sourceScope: item.sourceScope, provenance: clone(item.provenance), payload: clone(item.payload),
  };
}
function linkKey(uid, localWorkspaceId) { return hash({ uid, localWorkspaceId }); }
function migrationKey(uid, serverProjectId, idempotencyKey) { return hash({ uid, serverProjectId, idempotencyKey }); }

class InMemoryWorkspaceMigrationRepository {
  constructor(now = () => Date.now()) { this.now = now; this.links = new Map(); this.sessions = new Map(); this.items = new Map(); this.cloudItems = new Map(); }
  async claimLink({ uid, localWorkspaceId, serverProjectId, idempotencyKey }) {
    safeId(uid, 'uid'); safeId(localWorkspaceId, 'local_workspace'); safeId(serverProjectId, 'server_project'); safeId(idempotencyKey, 'idempotency');
    const key = linkKey(uid, localWorkspaceId); const existing = this.links.get(key);
    if (existing && existing.serverProjectId !== serverProjectId) throw new Error('workspace_already_linked');
    if (existing) return clone(existing);
    const link = { linkId: key, uid, localWorkspaceId, serverProjectId, state: 'LINKED', idempotencyKey, createdAtMs: this.now(), updatedAtMs: this.now() };
    this.links.set(key, link); return clone(link);
  }
  async begin({ uid, serverProjectId, localWorkspaceId, idempotencyKey, snapshotHash, items }) {
    safeId(uid, 'uid'); safeId(serverProjectId, 'server_project'); safeId(localWorkspaceId, 'local_workspace'); safeId(idempotencyKey, 'idempotency');
    const link = this.links.get(linkKey(uid, localWorkspaceId));
    if (!link || link.serverProjectId !== serverProjectId) throw new Error('workspace_not_linked');
    const manifest = validateManifest(items, snapshotHash); const key = migrationKey(uid, serverProjectId, idempotencyKey);
    const old = this.sessions.get(key); if (old) return clone(old);
    const session = { migrationId: key, uid, serverProjectId, localWorkspaceId, snapshotHash, manifest, nextCursor: 0, state: 'PENDING', createdAtMs: this.now(), updatedAtMs: this.now() };
    this.sessions.set(key, session); this.items.set(key, new Map()); return clone(session);
  }
  async push({ uid, migrationId, cursor, items, batchId }) {
    const session = this.sessions.get(migrationId); if (!session || session.uid !== uid) throw new Error('migration_not_found');
    if (session.state !== 'PENDING') throw new Error('migration_not_pending');
    if (!Number.isInteger(cursor) || cursor < 0 || !Array.isArray(items) || items.length === 0 || items.length > MAX_BATCH) throw new Error('cursor_conflict');
    safeId(batchId, 'batch');
    if (session.lastBatchId === batchId && session.lastBatchCursor === cursor) return clone({ migrationId, nextCursor: session.nextCursor, state: session.state });
    if (cursor !== session.nextCursor) throw new Error('cursor_conflict');
    const map = this.items.get(migrationId);
    for (let index = 0; index < items.length; index += 1) {
      const manifestItem = session.manifest[cursor + index]; if (!manifestItem) throw new Error('cursor_conflict');
      const clean = validatePayload(items[index], manifestItem); const key = itemKey(clean.kind, clean.id); const old = this.cloudItems.get(`${session.serverProjectId}:${key}`);
      if (old && old.contentHash !== clean.contentHash) { session.state = 'CONFLICT'; throw new Error('migration_conflict'); }
      map.set(key, clean);
      this.cloudItems.set(`${session.serverProjectId}:${key}`, clean);
    }
    session.nextCursor += items.length; session.lastBatchId = batchId; session.lastBatchCursor = cursor; session.updatedAtMs = this.now(); return clone({ migrationId, nextCursor: session.nextCursor, state: session.state });
  }
  async complete({ uid, migrationId }) {
    const session = this.sessions.get(migrationId); if (!session || session.uid !== uid) throw new Error('migration_not_found');
    if (session.state === 'COMPLETED') return clone({ migrationId, state: 'COMPLETED', snapshotHash: session.snapshotHash });
    if (session.state !== 'PENDING' || session.nextCursor !== session.manifest.length) throw new Error('migration_incomplete');
    session.state = 'COMPLETED'; session.updatedAtMs = this.now(); return clone({ migrationId, state: session.state, snapshotHash: session.snapshotHash });
  }
  async get({ uid, migrationId }) { const session = this.sessions.get(migrationId); if (!session || session.uid !== uid) return null; return clone(session); }
}

class FirestoreWorkspaceMigrationRepository {
  constructor(db, now = () => Date.now()) {
    if (!db || typeof db.collection !== 'function' || typeof db.runTransaction !== 'function') throw new TypeError('migration_database_required');
    this.db = db; this.now = now;
  }
  _linkRef(key) { return this.db.collection(LINK_COLLECTION).doc(key); }
  _sessionRef(id) { return this.db.collection(MIGRATION_COLLECTION).doc(id); }
  _itemRef(serverProjectId, key) { return this.db.collection(ITEM_COLLECTION).doc(`${hash(serverProjectId).slice(0, 24)}_${hash(key).slice(0, 24)}`); }
  async claimLink(input) {
    const uid = safeId(input.uid, 'uid'); const localWorkspaceId = safeId(input.localWorkspaceId, 'local_workspace'); const serverProjectId = safeId(input.serverProjectId, 'server_project'); const idempotencyKey = safeId(input.idempotencyKey, 'idempotency');
    const key = linkKey(uid, localWorkspaceId); const ref = this._linkRef(key); const now = this.now();
    return this.db.runTransaction(async (tx) => { const snap = await tx.get(ref); if (snap.exists) { const old = snap.data(); if (old.serverProjectId !== serverProjectId) throw new Error('workspace_already_linked'); return clone(old); } const link = { linkId: key, uid, localWorkspaceId, serverProjectId, state: 'LINKED', idempotencyKey, createdAtMs: now, updatedAtMs: now }; tx.create(ref, link); return link; });
  }
  async begin(input) {
    const uid = safeId(input.uid, 'uid'); const serverProjectId = safeId(input.serverProjectId, 'server_project'); const localWorkspaceId = safeId(input.localWorkspaceId, 'local_workspace'); const idempotencyKey = safeId(input.idempotencyKey, 'idempotency');
    const manifest = validateManifest(input.items, input.snapshotHash); const id = migrationKey(uid, serverProjectId, idempotencyKey); const ref = this._sessionRef(id); const link = await this._linkRef(linkKey(uid, localWorkspaceId)).get(); if (!link.exists || link.data().serverProjectId !== serverProjectId) throw new Error('workspace_not_linked');
    return this.db.runTransaction(async (tx) => { const old = await tx.get(ref); if (old.exists) return clone(old.data()); const now = this.now(); const session = { migrationId: id, uid, serverProjectId, localWorkspaceId, snapshotHash: input.snapshotHash, manifest, nextCursor: 0, state: 'PENDING', createdAtMs: now, updatedAtMs: now }; tx.create(ref, session); return session; });
  }
  async push(input) {
    const uid = safeId(input.uid, 'uid'); const migrationId = safeId(input.migrationId, 'migration'); const batchId = safeId(input.batchId, 'batch');
    if (!Number.isInteger(input.cursor) || !Array.isArray(input.items) || input.items.length === 0 || input.items.length > MAX_BATCH) throw new Error('cursor_conflict');
    const ref = this._sessionRef(migrationId);
    return this.db.runTransaction(async (tx) => {
      const snap = await tx.get(ref); if (!snap.exists || snap.data().uid !== uid) throw new Error('migration_not_found'); const session = snap.data();
      if (session.lastBatchId === batchId && session.lastBatchCursor === input.cursor) return { migrationId, nextCursor: session.nextCursor, state: session.state };
      if (session.state !== 'PENDING' || input.cursor !== session.nextCursor) throw new Error('cursor_conflict');
      const cleanItems = input.items.map((item, index) => validatePayload(item, session.manifest[input.cursor + index]));
      const itemRefs = cleanItems.map((item) => this._itemRef(session.serverProjectId, itemKey(item.kind, item.id)));
      const existingItems = await Promise.all(itemRefs.map((itemRef) => tx.get(itemRef)));
      const conflict = existingItems.findIndex((old, index) => old.exists && old.data().contentHash !== cleanItems[index].contentHash);
      if (conflict >= 0) {
        // Persist the terminal state in the same transaction, then report the
        // conflict outside it. Throwing here would roll the state update back.
        tx.update(ref, { state: 'CONFLICT', conflictItem: itemKey(cleanItems[conflict].kind, cleanItems[conflict].id), updatedAtMs: this.now() });
        return { migrationId, state: 'CONFLICT', conflict: true };
      }
      cleanItems.forEach((item, index) => { if (!existingItems[index].exists) tx.create(itemRefs[index], { serverProjectId: session.serverProjectId, migrationId, batchId, ...item, createdAtMs: this.now() }); });
      tx.update(ref, { nextCursor: session.nextCursor + cleanItems.length, lastBatchId: batchId, lastBatchCursor: input.cursor, updatedAtMs: this.now() });
      return { migrationId, nextCursor: session.nextCursor + cleanItems.length, state: 'PENDING' };
    }).then((result) => { if (result.conflict) throw new Error('migration_conflict'); return result; });
  }
  async complete({ uid, migrationId }) {
    const id = safeId(migrationId, 'migration'); const ref = this._sessionRef(id);
    return this.db.runTransaction(async (tx) => { const snap = await tx.get(ref); if (!snap.exists || snap.data().uid !== uid) throw new Error('migration_not_found'); const session = snap.data(); if (session.state === 'COMPLETED') return { migrationId: id, state: 'COMPLETED', snapshotHash: session.snapshotHash }; if (session.state !== 'PENDING' || session.nextCursor !== session.manifest.length) throw new Error('migration_incomplete'); tx.update(ref, { state: 'COMPLETED', updatedAtMs: this.now() }); return { migrationId: id, state: 'COMPLETED', snapshotHash: session.snapshotHash }; });
  }
  async get({ uid, migrationId }) { const id = safeId(migrationId, 'migration'); const snap = await this._sessionRef(id).get(); if (!snap.exists || snap.data().uid !== uid) return null; return clone(snap.data()); }
}

module.exports = { FirestoreWorkspaceMigrationRepository, InMemoryWorkspaceMigrationRepository, hash, manifestHash, validateManifest, validatePayload, MAX_BATCH, MAX_ITEMS };
