'use strict';

const crypto = require('node:crypto');

const CONNECTIONS = 'brokerConnectionMetadata';
const AUTHORIZATION_SESSIONS = 'brokerAuthorizationSessions';
const EVENTS = 'brokerConnectionEvents';
// Lifecycle events are operational audit metadata, not an immutable ledger. Keep them long
// enough for incident review, then let Firestore TTL remove them.
const EVENT_TTL_MS = 90 * 24 * 60 * 60 * 1000;
const RECORD_FIELDS = new Set([
  'keyHash', 'subjectUid', 'serverProjectId', 'airiUserId', 'projectId', 'providerId', 'connectionId', 'adapterVersion',
  'authMode', 'tokenStorageMode', 'connectionClass', 'ownerUid', 'sharingPolicy', 'state', 'grantedScopes', 'requestedScopes', 'health',
  'createdAtMs', 'updatedAtMs', 'version', 'explicitDisconnect', 'providerSubject',
  'providerTenant', 'providerResourceId',
]);
const HEALTH_FIELDS = new Set(['status', 'checkedAtMs', 'expiresAtMs', 'safeCode']);
const SAFE_CODE = /^[a-z0-9][a-z0-9_.-]{0,63}$/i;

class RepositoryConflictError extends Error {
  constructor() {
    super('Connection metadata changed concurrently');
    this.name = 'RepositoryConflictError';
    this.code = 'connection_conflict';
  }
}

function clone(value) {
  return value == null ? value : structuredClone(value);
}

function validHash(value) {
  return typeof value === 'string' && /^[a-f0-9]{64}$/.test(value);
}

function safeCode(value) {
  return typeof value === 'string' && SAFE_CODE.test(value) ? value : undefined;
}

/** Project and validate an explicit metadata schema; unrecognized fields fail closed. */
function metadataRecord(record) {
  if (!record || typeof record !== 'object' || Array.isArray(record)) throw new TypeError('Invalid connection metadata');
  for (const key of Object.keys(record)) {
    if (!RECORD_FIELDS.has(key)) throw new TypeError('Unsupported connection metadata field');
  }
  if (!validHash(record.keyHash) || !Number.isInteger(record.version) || record.version < 1 ||
      !Number.isFinite(record.createdAtMs) || !Number.isFinite(record.updatedAtMs) ||
      typeof record.state !== 'string' || typeof record.airiUserId !== 'string' ||
      typeof record.projectId !== 'string' || typeof record.providerId !== 'string' ||
      typeof record.connectionId !== 'string') throw new TypeError('Invalid connection metadata');
  if (![record.airiUserId, record.projectId, record.providerId, record.connectionId, record.state]
    .every((value) => value.length > 0 && value.length <= 128) ||
      !Number.isInteger(record.adapterVersion) || typeof record.authMode !== 'string' ||
      typeof record.tokenStorageMode !== 'string' || typeof record.explicitDisconnect !== 'boolean' ||
      !Array.isArray(record.requestedScopes) || !Array.isArray(record.grantedScopes) ||
      [...record.requestedScopes, ...record.grantedScopes].some((scope) => typeof scope !== 'string' || scope.length > 128)) {
    throw new TypeError('Invalid connection metadata');
  }
  if (record.subjectUid !== undefined && (typeof record.subjectUid !== 'string' || record.subjectUid !== record.airiUserId)) {
    throw new TypeError('Invalid connection subject metadata');
  }
  if (record.serverProjectId !== undefined && (typeof record.serverProjectId !== 'string' || record.serverProjectId !== record.projectId)) {
    throw new TypeError('Invalid connection project metadata');
  }
  if (!['PERSONAL_USER_CONNECTION', 'PROJECT_SHARED_CONNECTION'].includes(record.connectionClass || 'PERSONAL_USER_CONNECTION')) {
    throw new TypeError('Invalid connection class');
  }
  if (record.ownerUid !== undefined && (typeof record.ownerUid !== 'string' || record.ownerUid.length === 0 || record.ownerUid.length > 128)) {
    throw new TypeError('Invalid connection owner metadata');
  }
  if ((record.connectionClass || 'PERSONAL_USER_CONNECTION') === 'PERSONAL_USER_CONNECTION' && record.ownerUid !== undefined && record.ownerUid !== record.subjectUid) {
    throw new TypeError('Personal connection owner must match subject');
  }
  if (record.connectionClass === 'PROJECT_SHARED_CONNECTION' && record.ownerUid === undefined) {
    throw new TypeError('Shared connection owner is required');
  }
  if (record.sharingPolicy !== undefined && (!record.sharingPolicy || typeof record.sharingPolicy !== 'object' ||
      Array.isArray(record.sharingPolicy) || !Array.isArray(record.sharingPolicy.roles) || !Array.isArray(record.sharingPolicy.scopes) ||
      Object.keys(record.sharingPolicy).some((field) => !['roles', 'scopes'].includes(field)) ||
      record.sharingPolicy.roles.some((role) => typeof role !== 'string' || !['OWNER', 'ADMIN', 'EDITOR', 'VIEWER'].includes(role)) ||
      record.sharingPolicy.scopes.some((scope) => typeof scope !== 'string' || scope.length === 0 || scope.length > 128))) {
    throw new TypeError('Invalid sharing policy');
  }
  for (const field of ['providerSubject', 'providerTenant', 'providerResourceId']) {
    if (record[field] !== undefined && (typeof record[field] !== 'string' || record[field].length > 256)) {
      throw new TypeError('Invalid provider metadata');
    }
  }
  if (!record.health || typeof record.health !== 'object' || Array.isArray(record.health)) throw new TypeError('Invalid connection health metadata');
  for (const key of Object.keys(record.health)) {
    if (!HEALTH_FIELDS.has(key)) throw new TypeError('Unsupported health metadata field');
  }
  const health = {};
  for (const key of HEALTH_FIELDS) {
    const value = record.health[key];
    if (value === undefined) continue;
    if (key === 'status' && !['UNKNOWN', 'HEALTHY', 'DEGRADED', 'FAILED'].includes(value)) throw new TypeError('Invalid connection health metadata');
    if ((key === 'checkedAtMs' || key === 'expiresAtMs') && !Number.isFinite(value)) throw new TypeError('Invalid connection health metadata');
    if (key === 'safeCode' && safeCode(value) === undefined) throw new TypeError('Invalid connection health metadata');
    health[key] = key === 'safeCode' ? safeCode(value) : value;
  }
  const clean = {};
  for (const key of RECORD_FIELDS) {
    if (key === 'health') clean.health = health;
    else if (record[key] !== undefined) clean[key] = record[key];
  }
  // Persist a detached JSON-compatible metadata value only.
  return JSON.parse(JSON.stringify(clean));
}

function metadataEvent({ keyHash, version, type, fromState, toState, atMs, safeCode: code }) {
  if (!validHash(keyHash) || !Number.isInteger(version) || version < 1 ||
      typeof type !== 'string' || !/^[A-Z_]{1,48}$/.test(type) || !Number.isFinite(atMs)) {
    throw new TypeError('Invalid lifecycle event');
  }
  return {
    eventId: `${keyHash}_${String(version).padStart(12, '0')}`,
    keyHash,
    version,
    type,
    ...(typeof fromState === 'string' ? { fromState } : {}),
    ...(typeof toState === 'string' ? { toState } : {}),
    atMs,
    ...(safeCode(code) ? { safeCode: safeCode(code) } : {}),
  };
}

function eventDocument(event) {
  return { ...event, expiresAt: new Date(event.atMs + EVENT_TTL_MS) };
}

function validSessionId(sessionId) {
  return typeof sessionId === 'string' && sessionId.length > 0 && sessionId.length <= 128 && /^[A-Za-z0-9_-]+$/.test(sessionId);
}

/**
 * Firestore-backed metadata repository. The Admin Firestore instance is injected by the
 * caller. Every lifecycle mutation and its safe event are committed in one transaction.
 */
class FirestoreConnectionRepository {
  constructor(firestore) {
    if (!firestore || typeof firestore.runTransaction !== 'function' || typeof firestore.collection !== 'function') {
      throw new TypeError('FirestoreConnectionRepository requires Admin Firestore');
    }
    this.firestore = firestore;
  }

  async get(keyHash) {
    if (!validHash(keyHash)) throw new TypeError('Invalid connection key hash');
    const snapshot = await this.firestore.collection(CONNECTIONS).doc(keyHash).get();
    return snapshot.exists ? metadataRecord(snapshot.data()) : null;
  }

  async list({ subjectUid, serverProjectId, providerId, connectionId } = {}) {
    if (![subjectUid, serverProjectId].every((value) => typeof value === 'string' && value.length > 0 && value.length <= 128)) {
      throw new TypeError('Invalid connection list scope');
    }
    let query = this.firestore.collection(CONNECTIONS).where('subjectUid', '==', subjectUid);
    const snapshot = await query.get();
    return snapshot.docs.map((doc) => metadataRecord(doc.data())).filter((record) =>
      record.serverProjectId === serverProjectId &&
      (providerId === undefined || record.providerId === providerId) &&
      (connectionId === undefined || record.connectionId === connectionId));
  }

  async listProject({ serverProjectId, providerId, connectionId } = {}) {
    if (typeof serverProjectId !== 'string' || serverProjectId.length === 0 || serverProjectId.length > 128) throw new TypeError('Invalid project scope');
    const snapshot = await this.firestore.collection(CONNECTIONS).where('serverProjectId', '==', serverProjectId).get();
    return snapshot.docs.map((doc) => metadataRecord(doc.data())).filter((record) =>
      (providerId === undefined || record.providerId === providerId) && (connectionId === undefined || record.connectionId === connectionId));
  }

  async beginAuthorization(record, expectedVersion, sessionId, session, event) {
    const safeRecord = metadataRecord(record);
    const safeEvent = metadataEvent(event);
    if (!validSessionId(sessionId) || !session || session.keyHash !== safeRecord.keyHash ||
        session.providerId !== safeRecord.providerId || !Number.isFinite(session.expiresAtMs)) {
      throw new TypeError('Invalid authorization session metadata');
    }
    const recordRef = this.firestore.collection(CONNECTIONS).doc(safeRecord.keyHash);
    const sessionRef = this.firestore.collection(AUTHORIZATION_SESSIONS).doc(sessionId);
    const eventRef = this.firestore.collection(EVENTS).doc(safeEvent.eventId);
    return this.firestore.runTransaction(async (tx) => {
      const [current, existingSession, existingEvent] = await Promise.all([
        tx.get(recordRef), tx.get(sessionRef), tx.get(eventRef),
      ]);
      if (existingSession.exists || existingEvent.exists) return false;
      if (expectedVersion === null ? current.exists : (!current.exists || current.data().version !== expectedVersion)) return false;
      tx.set(recordRef, safeRecord);
      tx.set(sessionRef, {
        keyHash: safeRecord.keyHash,
        providerId: safeRecord.providerId,
        expiresAtMs: session.expiresAtMs,
        expiresAt: new Date(session.expiresAtMs),
      });
      tx.set(eventRef, eventDocument(safeEvent));
      return true;
    });
  }

  async compareAndSet(record, expectedVersion, event) {
    const safeRecord = metadataRecord(record);
    const safeEvent = metadataEvent(event);
    if (safeRecord.version !== expectedVersion + 1) throw new TypeError('Connection version must increase by one');
    const recordRef = this.firestore.collection(CONNECTIONS).doc(safeRecord.keyHash);
    const eventRef = this.firestore.collection(EVENTS).doc(safeEvent.eventId);
    return this.firestore.runTransaction(async (tx) => {
      const [current, existingEvent] = await Promise.all([tx.get(recordRef), tx.get(eventRef)]);
      if (!current.exists || current.data().version !== expectedVersion || existingEvent.exists) return false;
      tx.set(recordRef, safeRecord);
      tx.set(eventRef, eventDocument(safeEvent));
      return true;
    });
  }

  /** Atomically removes a live authorization nonce before returning it to its consumer. */
  async consumeAuthorizationSession({ sessionId, keyHash, providerId, nowMs }) {
    if (!validSessionId(sessionId) || !validHash(keyHash) || typeof providerId !== 'string' || !Number.isFinite(nowMs)) {
      return { status: 'invalid' };
    }
    const ref = this.firestore.collection(AUTHORIZATION_SESSIONS).doc(sessionId);
    return this.firestore.runTransaction(async (tx) => {
      const snapshot = await tx.get(ref);
      if (!snapshot.exists) return { status: 'invalid' };
      const session = snapshot.data();
      if (session.keyHash !== keyHash || session.providerId !== providerId) return { status: 'invalid' };
      tx.delete(ref);
      if (session.expiresAtMs <= nowMs) return { status: 'expired' };
      return { status: 'consumed' };
    });
  }
}

/** In-memory repository matching the Firestore transaction semantics for local tests. */
class InMemoryConnectionRepository {
  constructor() {
    this.records = new Map();
    this.sessions = new Map();
    this.events = new Map();
    this.queue = Promise.resolve();
  }

  _transaction(fn) {
    const run = this.queue.then(fn);
    this.queue = run.catch(() => {});
    return run;
  }

  async get(keyHash) {
    await this.queue;
    const record = this.records.get(keyHash);
    return record ? clone(record) : null;
  }

  async list({ subjectUid, serverProjectId, providerId, connectionId } = {}) {
    if (![subjectUid, serverProjectId].every((value) => typeof value === 'string' && value.length > 0 && value.length <= 128)) {
      throw new TypeError('Invalid connection list scope');
    }
    return [...this.records.values()].filter((record) =>
      record.subjectUid === subjectUid && record.serverProjectId === serverProjectId &&
      (providerId === undefined || record.providerId === providerId) &&
      (connectionId === undefined || record.connectionId === connectionId)).map(clone);
  }

  async listProject({ serverProjectId, providerId, connectionId } = {}) {
    if (typeof serverProjectId !== 'string' || serverProjectId.length === 0 || serverProjectId.length > 128) throw new TypeError('Invalid project scope');
    return [...this.records.values()].filter((record) => record.serverProjectId === serverProjectId &&
      (providerId === undefined || record.providerId === providerId) && (connectionId === undefined || record.connectionId === connectionId)).map(clone);
  }

  beginAuthorization(record, expectedVersion, sessionId, session, event) {
    return this._transaction(() => {
      const safeRecord = metadataRecord(record);
      const safeEvent = metadataEvent(event);
      const current = this.records.get(safeRecord.keyHash);
      if (this.sessions.has(sessionId) || this.events.has(safeEvent.eventId) ||
          (expectedVersion === null ? !!current : !current || current.version !== expectedVersion)) return false;
      this.records.set(safeRecord.keyHash, safeRecord);
      this.sessions.set(sessionId, { keyHash: safeRecord.keyHash, providerId: safeRecord.providerId, expiresAtMs: session.expiresAtMs });
      this.events.set(safeEvent.eventId, safeEvent);
      return true;
    });
  }

  compareAndSet(record, expectedVersion, event) {
    return this._transaction(() => {
      const safeRecord = metadataRecord(record);
      const safeEvent = metadataEvent(event);
      const current = this.records.get(safeRecord.keyHash);
      if (safeRecord.version !== expectedVersion + 1 || !current || current.version !== expectedVersion || this.events.has(safeEvent.eventId)) return false;
      this.records.set(safeRecord.keyHash, safeRecord);
      this.events.set(safeEvent.eventId, safeEvent);
      return true;
    });
  }

  consumeAuthorizationSession({ sessionId, keyHash, providerId, nowMs }) {
    return this._transaction(() => {
      const session = this.sessions.get(sessionId);
      if (!session || session.keyHash !== keyHash || session.providerId !== providerId) return { status: 'invalid' };
      this.sessions.delete(sessionId);
      return { status: session.expiresAtMs <= nowMs ? 'expired' : 'consumed' };
    });
  }

  clear() {
    return this._transaction(() => {
      this.records.clear();
      this.sessions.clear();
      this.events.clear();
    });
  }
}

module.exports = {
  FirestoreConnectionRepository,
  InMemoryConnectionRepository,
  RepositoryConflictError,
  COLLECTIONS: Object.freeze({ CONNECTIONS, AUTHORIZATION_SESSIONS, EVENTS }),
  metadataRecord,
  EVENT_TTL_MS,
};
