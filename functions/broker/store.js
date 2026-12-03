'use strict';
/**
 * Temporary broker state: operations (idempotency + sealed result, TTL <= 15 min), refresh leases
 * and rate counters. NO credential is ever stored in the clear: a sealed result is HPKE
 * ciphertext addressed to a device key the server does not hold. Collections are closed to
 * clients by firestore.rules and expire through a Firestore TTL policy on `expiresAt`.
 *
 * Logic runs against a tiny transactional KV seam so the same code is exercised by tests
 * (in-memory) and in production (Firestore).
 */
const crypto = require('node:crypto');

const OPS = 'brokerOperations';
const LEASES = 'brokerLeases';
const RATE = 'brokerRate';
const MAX_RESULT_TTL_MS = 15 * 60 * 1000;

const hash = (...parts) => crypto.createHash('sha256').update(parts.join('|')).digest('hex');
const withExpiry = (data, expiresAtMs) => ({ ...data, expiresAtMs, expiresAt: new Date(expiresAtMs) });

function createStore(kv, { now = Date.now, leaseMs = 60_000, resultTtlMs = MAX_RESULT_TTL_MS } = {}) {
  const ttl = Math.min(resultTtlMs, MAX_RESULT_TTL_MS);
  const live = (doc) => (doc && doc.expiresAtMs > now() ? doc : null); // TTL deletion lags: never trust an expired doc

  return {
    /** -> {state: 'new'|'replay'|'failed_replay'|'in_progress'|'conflict'|'lease_held', ...} */
    begin({ id, uid, projectId, serverProjectId, provider, connectionId, kind, fingerprint, useLease }) {
      return kv.runTransaction(async (tx) => {
        const t = now();
        const tenant = serverProjectId || projectId;
        const leaseId = hash(uid, tenant, provider, connectionId);
        const op = live(await tx.get(OPS, id));
        const lease = useLease ? live(await tx.get(LEASES, leaseId)) : null;
        if (op) {
          const same = op.uid === uid && (op.serverProjectId || op.projectId) === tenant && op.provider === provider && op.connectionId === connectionId &&
            op.kind === kind && op.fingerprint === fingerprint;
          if (!same) return { state: 'conflict' };
          if (op.status === 'COMPLETED') return { state: 'replay', sealed: op.sealed };
          if (op.status === 'FAILED') return { state: 'failed_replay', code: op.failCode };
          if (op.leaseUntilMs > t) return { state: 'in_progress' };
          // A PENDING operation whose attempt died: take it over below.
        }
        if (useLease && lease && lease.holder !== id) return { state: 'lease_held' };
        if (useLease) tx.set(LEASES, leaseId, withExpiry({ holder: id, uid, serverProjectId: tenant, projectId: tenant }, t + leaseMs));
        tx.set(OPS, id, withExpiry({
          uid, serverProjectId: tenant, projectId: tenant, provider, connectionId, kind, fingerprint, status: 'PENDING', leaseUntilMs: t + leaseMs, createdAtMs: t,
        }, t + ttl));
        return { state: 'new' };
      });
    },

    complete({ id, uid, projectId, serverProjectId, provider, connectionId, useLease, sealed }) {
      return kv.runTransaction(async (tx) => {
        const tenant = serverProjectId || projectId;
        const op = live(await tx.get(OPS, id));
        const leaseId = hash(uid, tenant, provider, connectionId);
        const lease = await readLease(tx, useLease, leaseId);
        if (!op || op.uid !== uid || (op.serverProjectId || op.projectId) !== tenant || op.provider !== provider || op.connectionId !== connectionId || op.status !== 'PENDING') return false;
        tx.set(OPS, id, withExpiry({ ...stripExpiry(op), status: 'COMPLETED', sealed }, now() + ttl));
        dropLease(tx, lease, leaseId, id);
        return true;
      });
    },

    fail({ id, uid, projectId, serverProjectId, provider, connectionId, useLease, code }) {
      return kv.runTransaction(async (tx) => {
        const tenant = serverProjectId || projectId;
        const op = live(await tx.get(OPS, id));
        const leaseId = hash(uid, tenant, provider, connectionId);
        const lease = await readLease(tx, useLease, leaseId);
        if (!op || op.uid !== uid || (op.serverProjectId || op.projectId) !== tenant || op.provider !== provider || op.connectionId !== connectionId) return false;
        tx.set(OPS, id, withExpiry({ ...stripExpiry(op), status: 'FAILED', failCode: code }, now() + ttl));
        dropLease(tx, lease, leaseId, id);
        return true;
      });
    },

    /** Transient provider failure: the attempt left no trace, so a retry may call the provider again. */
    release({ id, uid, projectId, serverProjectId, provider, connectionId, useLease }) {
      return kv.runTransaction(async (tx) => {
        const tenant = serverProjectId || projectId;
        const op = live(await tx.get(OPS, id));
        const leaseId = hash(uid, tenant, provider, connectionId);
        const lease = await readLease(tx, useLease, leaseId);
        if (op && op.uid === uid && (op.serverProjectId || op.projectId) === tenant && op.provider === provider && op.connectionId === connectionId) tx.delete(OPS, id);
        dropLease(tx, lease, leaseId, id);
        return true;
      });
    },

    /** Device confirms it persisted the result: the sealed copy is deleted immediately. */
    ack({ id, uid, projectId, serverProjectId, provider, connectionId }) {
      return kv.runTransaction(async (tx) => {
        const tenant = serverProjectId || projectId;
        const op = await tx.get(OPS, id);
        if (!op) return 'ok';
        if (op.uid !== uid || (op.serverProjectId || op.projectId) !== tenant || (provider !== undefined && op.provider !== provider) || (connectionId !== undefined && op.connectionId !== connectionId)) return 'conflict';
        tx.delete(OPS, id);
        return 'ok';
      });
    },

    /** Fixed-window counter per (uid, provider, bucket). */
    allow({ uid, projectId, serverProjectId, provider, bucket, limit, windowMs }) {
      return kv.runTransaction(async (tx) => {
        const t = now();
        const id = hash(uid, serverProjectId || projectId, provider, bucket);
        const cur = await tx.get(RATE, id);
        const fresh = !cur || cur.windowStartMs + windowMs <= t;
        const count = fresh ? 1 : cur.count + 1;
        const windowStartMs = fresh ? t : cur.windowStartMs;
        if (count > limit) return false;
        tx.set(RATE, id, withExpiry({ count, windowStartMs }, windowStartMs + windowMs + 60_000));
        return true;
      });
    },
  };

  // Firestore requires every read of a transaction to precede its first write.
  async function readLease(tx, useLease, leaseId) {
    return useLease ? tx.get(LEASES, leaseId) : null;
  }
  function dropLease(tx, lease, leaseId, holder) {
    if (lease && lease.holder === holder) tx.delete(LEASES, leaseId);
  }
}

function stripExpiry(doc) {
  const { expiresAt, expiresAtMs, ...rest } = doc; // eslint-disable-line no-unused-vars
  return rest;
}

/** Serialising in-memory KV with Firestore-like transaction isolation (tests, local use). */
function memoryKv() {
  const data = new Map();
  let queue = Promise.resolve();
  const key = (c, id) => `${c}/${id}`;
  return {
    _data: data,
    runTransaction(fn) {
      const run = queue.then(async () => {
        const writes = [];
        const tx = {
          get: async (c, id) => { const v = data.get(key(c, id)); return v ? structuredClone(v) : null; },
          set: (c, id, v) => writes.push(['set', c, id, structuredClone(v)]),
          delete: (c, id) => writes.push(['del', c, id]),
        };
        const result = await fn(tx);
        for (const [op, c, id, v] of writes) { if (op === 'set') data.set(key(c, id), v); else data.delete(key(c, id)); }
        return result;
      });
      queue = run.catch(() => {});
      return run;
    },
  };
}

/** Firestore adapter (Admin SDK). Reads precede writes inside each transaction body. */
function firestoreKv(db) {
  return {
    runTransaction: (fn) => db.runTransaction((t) => fn({
      get: async (c, id) => { const s = await t.get(db.collection(c).doc(id)); return s.exists ? s.data() : null; },
      set: (c, id, v) => { t.set(db.collection(c).doc(id), v); },
      delete: (c, id) => { t.delete(db.collection(c).doc(id)); },
    })),
  };
}

module.exports = { createStore, memoryKv, firestoreKv, MAX_RESULT_TTL_MS, COLLECTIONS: [OPS, LEASES, RATE] };
