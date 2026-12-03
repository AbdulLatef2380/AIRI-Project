'use strict';

const crypto = require('node:crypto');

const COLLECTION = 'githubAppInstallations';
const STATES = new Set(['ACTIVE', 'REVOKED', 'REMOVED', 'SUSPENDED', 'AMBIGUOUS']);
const REPOSITORY = /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/;

function clone(value) { return value == null ? value : JSON.parse(JSON.stringify(value)); }
function keyDigest({ subjectUid, serverProjectId, connectionId }) {
  if (![subjectUid, serverProjectId, connectionId].every((value) => typeof value === 'string' && value.length > 0 && value.length <= 128)) throw new TypeError('Invalid GitHub App connection key');
  return crypto.createHash('sha256').update([subjectUid, serverProjectId, 'github_app', connectionId].map((value) => `${value.length}:${value}`).join('|')).digest('hex');
}
function metadata(input) {
  if (!input || typeof input !== 'object' || !/^[a-f0-9]{64}$/.test(input.keyHash)) throw new TypeError('Invalid GitHub App metadata');
  if (![input.subjectUid, input.serverProjectId, input.connectionId].every((value) => typeof value === 'string' && value.length > 0 && value.length <= 128)) throw new TypeError('Invalid GitHub App identity');
  if (keyDigest(input) !== input.keyHash) throw new TypeError('GitHub App tenant key mismatch');
  if (!Number.isInteger(input.installationId) || input.installationId < 1) throw new TypeError('Invalid GitHub installation');
  if (!Array.isArray(input.repositories) || input.repositories.length === 0 || input.repositories.length > 500 || input.repositories.some((repo) => typeof repo !== 'string' || !REPOSITORY.test(repo))) throw new TypeError('Invalid GitHub repository allow-list');
  if (!STATES.has(input.state)) throw new TypeError('Invalid GitHub App state');
  if (!Number.isInteger(input.version) || input.version < 1 || !Number.isFinite(input.createdAtMs) || !Number.isFinite(input.updatedAtMs)) throw new TypeError('Invalid GitHub App version metadata');
  if (!Number.isInteger(input.accountId) || input.accountId < 1 || typeof input.accountLogin !== 'string' || input.accountLogin.length === 0 || input.accountLogin.length > 128) throw new TypeError('Invalid GitHub account metadata');
  if (!input.permissions || input.permissions.contents !== 'read' || input.permissions.metadata !== 'read' || Object.keys(input.permissions).some((key) => !['contents', 'metadata'].includes(key))) throw new TypeError('Invalid GitHub App permissions');
  if (input.lastTokenExpiresAtMs !== undefined && !Number.isFinite(input.lastTokenExpiresAtMs)) throw new TypeError('Invalid GitHub token expiry metadata');
  return clone({
    keyHash: input.keyHash, subjectUid: input.subjectUid, serverProjectId: input.serverProjectId, providerId: 'github_app', connectionId: input.connectionId,
    installationId: input.installationId, accountId: input.accountId, accountLogin: input.accountLogin,
    repositories: [...new Set(input.repositories)].sort(), permissions: { contents: 'read', metadata: 'read' },
    state: input.state, version: input.version, createdAtMs: input.createdAtMs, updatedAtMs: input.updatedAtMs,
    ...(input.lastTokenExpiresAtMs === undefined ? {} : { lastTokenExpiresAtMs: input.lastTokenExpiresAtMs }),
  });
}

class FirestoreGithubAppStore {
  constructor(firestore, now = () => Date.now()) {
    if (!firestore || typeof firestore.collection !== 'function' || typeof firestore.runTransaction !== 'function') throw new TypeError('FirestoreGithubAppStore requires Admin Firestore');
    this.firestore = firestore;
    this.now = now;
  }
  _ref(keyHash) { return this.firestore.collection(COLLECTION).doc(keyHash); }
  async get(key) {
    const hash = typeof key === 'string' ? key : keyDigest(key);
    const snap = await this._ref(hash).get();
    return snap.exists ? metadata(snap.data()) : null;
  }
  async upsert(input) {
    const next = metadata(input);
    const ref = this._ref(next.keyHash);
    await this.firestore.runTransaction(async (tx) => {
      const current = await tx.get(ref);
      const old = current.exists ? metadata(current.data()) : null;
      if (old && old.version !== next.version - 1) throw new Error('github_app_metadata_conflict');
      tx.set(ref, next);
    });
    return next;
  }
  async transitionByInstallation(installationId, state) {
    if (!Number.isInteger(installationId) || installationId < 1 || !STATES.has(state)) throw new TypeError('Invalid GitHub installation transition');
    const snapshot = await this.firestore.collection(COLLECTION).where('installationId', '==', installationId).get();
    const updated = [];
    await Promise.all(snapshot.docs.map(async (doc) => {
      await this.firestore.runTransaction(async (tx) => {
        const currentSnap = await tx.get(doc.ref);
        if (!currentSnap.exists) return;
        const current = metadata(currentSnap.data());
        if (current.state === 'REMOVED' && state !== 'REMOVED') return;
        const next = { ...current, state, version: current.version + 1, updatedAtMs: this.now() };
        tx.set(doc.ref, metadata(next));
        updated.push(next.keyHash);
      });
    }));
    return updated;
  }
  async listByInstallation(installationId) {
    if (!Number.isInteger(installationId) || installationId < 1) throw new TypeError('Invalid GitHub installation');
    const snapshot = await this.firestore.collection(COLLECTION).where('installationId', '==', installationId).get();
    return snapshot.docs.map((doc) => metadata(doc.data()));
  }
}

class InMemoryGithubAppStore {
  constructor(now = () => Date.now()) { this.rows = new Map(); this.now = now; }
  async get(key) { const hash = typeof key === 'string' ? key : keyDigest(key); return clone(this.rows.get(hash) || null); }
  async upsert(input) {
    const next = metadata(input); const old = this.rows.get(next.keyHash);
    if (old && old.version !== next.version - 1) throw new Error('github_app_metadata_conflict');
    this.rows.set(next.keyHash, next); return clone(next);
  }
  async transitionByInstallation(installationId, state) {
    const updated = [];
    for (const [hash, row] of this.rows) if (row.installationId === installationId && !(row.state === 'REMOVED' && state !== 'REMOVED')) {
      this.rows.set(hash, metadata({ ...row, state, version: row.version + 1, updatedAtMs: this.now() })); updated.push(hash);
    }
    return updated;
  }
  async listByInstallation(installationId) {
    return [...this.rows.values()].filter((row) => row.installationId === installationId).map(clone);
  }
}

module.exports = { COLLECTION, FirestoreGithubAppStore, InMemoryGithubAppStore, keyDigest, metadata };
