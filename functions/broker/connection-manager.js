'use strict';

/**
 * Metadata-only connection lifecycle manager.
 *
 * This module deliberately does not perform provider HTTP, read secrets, or store token
 * material. Provider operations are injected as handlers so the existing Generic OAuth
 * Broker can remain unchanged while lifecycle and tenant isolation are introduced.
 */

const crypto = require('node:crypto');
const { STORAGE_MODES } = require('./registry');

const CONNECTION_STATES = Object.freeze([
  'DISCONNECTED',
  'AUTHORIZING',
  'CONNECTED_UNVERIFIED',
  'HEALTHY',
  'DEGRADED',
  'EXPIRED',
  'REAUTH_REQUIRED',
  'REVOKED',
  'ERROR',
  'DISCONNECTING',
]);

const HEALTH_STATUSES = Object.freeze(['UNKNOWN', 'HEALTHY', 'DEGRADED', 'FAILED']);

const TRANSITIONS = Object.freeze({
  DISCONNECTED: ['AUTHORIZING'],
  AUTHORIZING: ['CONNECTED_UNVERIFIED', 'REAUTH_REQUIRED', 'ERROR', 'DISCONNECTING'],
  CONNECTED_UNVERIFIED: ['HEALTHY', 'DEGRADED', 'EXPIRED', 'REAUTH_REQUIRED', 'ERROR', 'DISCONNECTING'],
  HEALTHY: ['DEGRADED', 'EXPIRED', 'REAUTH_REQUIRED', 'REVOKED', 'DISCONNECTING'],
  DEGRADED: ['AUTHORIZING', 'HEALTHY', 'EXPIRED', 'REAUTH_REQUIRED', 'REVOKED', 'DISCONNECTING'],
  EXPIRED: ['AUTHORIZING', 'REAUTH_REQUIRED', 'DISCONNECTING'],
  REAUTH_REQUIRED: ['AUTHORIZING', 'DISCONNECTING'],
  REVOKED: ['AUTHORIZING', 'DISCONNECTING'],
  ERROR: ['AUTHORIZING', 'DISCONNECTING'],
  DISCONNECTING: ['DISCONNECTED'],
});

class ConnectionManagerError extends Error {
  constructor(code, message, details = {}) {
    super(message);
    this.name = 'ConnectionManagerError';
    this.code = code;
    this.details = details;
  }
}

function isNonEmptyString(value) {
  return typeof value === 'string' && value.trim().length > 0;
}

function clone(value) {
  return JSON.parse(JSON.stringify(value));
}

function freezeDeep(value) {
  if (value === null || typeof value !== 'object') return value;
  for (const child of Object.values(value)) freezeDeep(child);
  return Object.freeze(value);
}

function validateConnectionKey(key) {
  if (!key || typeof key !== 'object') throw new ConnectionManagerError('invalid_connection_key', 'Connection key is required');
  for (const field of ['airiUserId', 'projectId', 'providerId', 'connectionId']) {
    if (!isNonEmptyString(key[field])) {
      throw new ConnectionManagerError('invalid_connection_key', `${field} is required`, { field });
    }
    if (key[field].length > 128) {
      throw new ConnectionManagerError('invalid_connection_key', `${field} exceeds maximum length`, { field });
    }
  }
  if (/\s/.test(key.connectionId) || /[\\/]/.test(key.connectionId)) {
    throw new ConnectionManagerError('invalid_connection_id', 'connectionId must be opaque and path-safe');
  }
  return {
    airiUserId: key.airiUserId,
    projectId: key.projectId,
    providerId: key.providerId,
    connectionId: key.connectionId,
  };
}

function canonicalKey(key) {
  return [key.airiUserId, key.projectId, key.providerId, key.connectionId]
    .map((part) => `${part.length}:${part}`)
    .join('|');
}

function hashConnectionKey(key) {
  return crypto.createHash('sha256').update(canonicalKey(key)).digest('hex');
}

function defaultAuthorize(key, caller) {
  return Boolean(caller && caller.airiUserId === key.airiUserId);
}

function unique(values) {
  return [...new Set((values || []).filter(isNonEmptyString))];
}

function safeSnapshot(record) {
  const snapshot = clone(record);
  delete snapshot.token;
  delete snapshot.accessToken;
  delete snapshot.refreshToken;
  delete snapshot.authorizationCode;
  return freezeDeep(snapshot);
}

class InMemoryConnectionRepository {
  constructor() {
    this.records = new Map();
  }

  async get(keyHash) {
    const record = this.records.get(keyHash);
    return record ? clone(record) : null;
  }

  async put(record) {
    this.records.set(record.keyHash, clone(record));
    return clone(record);
  }

  async delete(keyHash) {
    this.records.delete(keyHash);
  }

  async clear() {
    this.records.clear();
  }
}

class ConnectionManager {
  constructor({
    registry,
    repository = new InMemoryConnectionRepository(),
    now = () => Date.now(),
    idGenerator = () => crypto.randomBytes(18).toString('base64url'),
    authorize = defaultAuthorize,
    healthChecker = null,
    refreshHandler = null,
    revokeHandler = null,
  } = {}) {
    if (!registry || typeof registry.get !== 'function' || typeof registry.validateScopeRequest !== 'function') {
      throw new TypeError('ConnectionManager requires a ProviderAdapterRegistry');
    }
    this.registry = registry;
    this.repository = repository;
    this.now = now;
    this.idGenerator = idGenerator;
    this.authorize = authorize;
    this.healthChecker = healthChecker;
    this.refreshHandler = refreshHandler;
    this.revokeHandler = revokeHandler;
    this.sessions = new Map();
  }

  _key(key) {
    const normalized = validateConnectionKey(key);
    return { value: normalized, hash: hashConnectionKey(normalized) };
  }

  _assertAccess(key, caller) {
    if (!this.authorize(key, caller)) {
      throw new ConnectionManagerError('connection_forbidden', 'Caller is not authorized for this connection');
    }
  }

  _provider(key) {
    const provider = this.registry.get(key.providerId);
    if (!provider) throw new ConnectionManagerError('provider_not_registered', `Provider is not registered: ${key.providerId}`);
    if (!provider.enabledInRelease || !['DEVICE_VERIFIED', 'ENABLED'].includes(provider.evidenceStatus)) {
      throw new ConnectionManagerError('provider_not_enabled', `Provider is not enabled: ${key.providerId}`);
    }
    return provider;
  }

  async _record(ref) {
    return this.repository.get(ref.hash);
  }

  _transition(record, nextState) {
    if (record.state === nextState) return;
    if (!(TRANSITIONS[record.state] || []).includes(nextState)) {
      throw new ConnectionManagerError('invalid_state_transition', `${record.state} cannot transition to ${nextState}`, {
        from: record.state,
        to: nextState,
      });
    }
    record.state = nextState;
  }

  async beginAuthorization({ key, requestedScopes, mode, caller }) {
    const ref = this._key(key);
    this._assertAccess(ref.value, caller);
    const provider = this._provider(ref.value);
    if (!STORAGE_MODES.includes(mode)) throw new ConnectionManagerError('invalid_storage_mode', `Unknown storage mode: ${mode}`);
    const scopeValidation = this.registry.validateScopeRequest(ref.value.providerId, requestedScopes);
    if (!scopeValidation.ok) {
      throw new ConnectionManagerError('invalid_scope_request', 'Requested scopes are not allowed', scopeValidation);
    }

    const existing = await this._record(ref);
    if (existing && !['DISCONNECTED', 'DEGRADED', 'EXPIRED', 'REAUTH_REQUIRED', 'REVOKED', 'ERROR'].includes(existing.state)) {
      throw new ConnectionManagerError('connection_busy', `Cannot authorize from ${existing.state}`);
    }
    const now = this.now();
    const sessionId = this.idGenerator();
    const record = {
      keyHash: ref.hash,
      airiUserId: ref.value.airiUserId,
      projectId: ref.value.projectId,
      providerId: ref.value.providerId,
      connectionId: ref.value.connectionId,
      adapterVersion: provider.adapterVersion,
      authMode: provider.authMode,
      tokenStorageMode: mode,
      state: 'AUTHORIZING',
      grantedScopes: [],
      requestedScopes: unique(requestedScopes),
      health: { status: 'UNKNOWN' },
      createdAtMs: existing ? existing.createdAtMs : now,
      updatedAtMs: now,
      version: existing ? existing.version + 1 : 1,
      explicitDisconnect: false,
    };
    await this.repository.put(record);
    this.sessions.set(sessionId, { keyHash: ref.hash, providerId: ref.value.providerId, expiresAtMs: now + 10 * 60 * 1000 });
    return freezeDeep({ sessionId, providerId: ref.value.providerId, authorizationState: 'AUTHORIZING', requestedScopes: record.requestedScopes });
  }

  async completeAuthorization({ key, sessionId, callback = {}, grantedScopes, caller }) {
    const ref = this._key(key);
    this._assertAccess(ref.value, caller);
    const provider = this._provider(ref.value);
    const session = this.sessions.get(sessionId);
    if (!session || session.keyHash !== ref.hash || session.providerId !== provider.providerId || session.expiresAtMs <= this.now()) {
      if (session && session.keyHash === ref.hash && session.expiresAtMs <= this.now()) {
        const expiredRecord = await this._record(ref);
        if (expiredRecord && expiredRecord.state === 'AUTHORIZING') {
          expiredRecord.state = 'REAUTH_REQUIRED';
          expiredRecord.updatedAtMs = this.now();
          await this.repository.put(expiredRecord);
        }
        this.sessions.delete(sessionId);
      }
      throw new ConnectionManagerError('authorization_session_invalid', 'Authorization session is invalid or expired');
    }
    this.sessions.delete(sessionId);
    const record = await this._record(ref);
    if (!record || record.state !== 'AUTHORIZING') throw new ConnectionManagerError('connection_not_authorizing', 'Connection is not awaiting authorization');
    const scopes = unique(grantedScopes);
    const coverage = this.registry.validateGrantedScopes(ref.value.providerId, record.requestedScopes, scopes);
    if (!coverage.ok) {
      record.state = 'REAUTH_REQUIRED';
      record.updatedAtMs = this.now();
      await this.repository.put(record);
      throw new ConnectionManagerError('scope_insufficient', 'Provider did not grant the requested scopes', coverage);
    }
    record.grantedScopes = scopes;
    record.providerSubject = isNonEmptyString(callback.providerSubject) ? callback.providerSubject : undefined;
    record.providerTenant = isNonEmptyString(callback.providerTenant) ? callback.providerTenant : undefined;
    record.providerResourceId = isNonEmptyString(callback.providerResourceId) ? callback.providerResourceId : undefined;
    record.health = { status: 'UNKNOWN' };
    record.updatedAtMs = this.now();
    this._transition(record, 'CONNECTED_UNVERIFIED');
    await this.repository.put(record);
    return safeSnapshot(record);
  }

  async get({ key, caller }) {
    const ref = this._key(key);
    this._assertAccess(ref.value, caller);
    const record = await this._record(ref);
    return record ? safeSnapshot(record) : null;
  }

  async healthCheck({ key, force = false, caller }) {
    const ref = this._key(key);
    this._assertAccess(ref.value, caller);
    const provider = this._provider(ref.value);
    const record = await this._record(ref);
    if (!record) throw new ConnectionManagerError('connection_not_found', 'Connection does not exist');
    if (!force && record.health.expiresAtMs && record.health.expiresAtMs > this.now()) return freezeDeep({ ...record.health, cached: true });
    if (!this.healthChecker) throw new ConnectionManagerError('health_checker_not_configured', 'A provider health checker is required');

    let result;
    try {
      result = await this.healthChecker({ provider, record: safeSnapshot(record) });
    } catch (_) {
      // Provider/network details never cross the lifecycle boundary. A failed
      // probe is a typed state, not an exception containing raw provider text.
      result = { status: 'FAILED', safeCode: 'provider_unavailable' };
    }
    const healthStatus = HEALTH_STATUSES.includes(result && result.status) ? result.status : 'FAILED';
    record.health = {
      status: healthStatus,
      checkedAtMs: this.now(),
      expiresAtMs: this.now() + (Number.isInteger(result && result.ttlMs) && result.ttlMs > 0 ? result.ttlMs : 60_000),
      safeCode: isNonEmptyString(result && result.safeCode) ? result.safeCode : undefined,
    };
    if (result && result.revoked) this._transition(record, 'REAUTH_REQUIRED');
    else if (result && result.insufficientScope) this._transition(record, 'DEGRADED');
    else if (healthStatus === 'HEALTHY') {
      const coverage = this.registry.validateGrantedScopes(ref.value.providerId, provider.health.requiredScopes, record.grantedScopes);
      if (!coverage.ok) {
        record.health.status = 'DEGRADED';
        record.health.safeCode = 'scope_insufficient';
        this._transition(record, 'DEGRADED');
      } else this._transition(record, 'HEALTHY');
    } else if (record.state === 'CONNECTED_UNVERIFIED' || record.state === 'HEALTHY') {
      this._transition(record, healthStatus === 'FAILED' ? 'ERROR' : 'DEGRADED');
    }
    record.updatedAtMs = this.now();
    await this.repository.put(record);
    return freezeDeep({ ...record.health, state: record.state, cached: false });
  }

  async requireHealthy({ key, action, caller }) {
    const snapshot = await this.get({ key, caller });
    if (!snapshot) throw new ConnectionManagerError('connection_not_found', 'Connection does not exist');
    if (snapshot.state !== 'HEALTHY' || snapshot.health.status !== 'HEALTHY') {
      throw new ConnectionManagerError('connection_not_healthy', 'Connection must pass a health check before execution', { state: snapshot.state });
    }
    const requiredScopes = unique(action && action.requiredScopes);
    const coverage = this.registry.validateGrantedScopes(snapshot.providerId, requiredScopes, snapshot.grantedScopes);
    if (!coverage.ok) throw new ConnectionManagerError('scope_insufficient', 'Connection lacks scopes for this action', coverage);
    return freezeDeep({
      type: 'AIRI_ACCESS_HANDLE',
      keyHash: snapshot.keyHash,
      connectionId: snapshot.connectionId,
      providerId: snapshot.providerId,
      tokenStorageMode: snapshot.tokenStorageMode,
      version: snapshot.version,
    });
  }

  async refreshIfNeeded({ key, force = false, caller }) {
    const ref = this._key(key);
    this._assertAccess(ref.value, caller);
    const record = await this._record(ref);
    if (!record) throw new ConnectionManagerError('connection_not_found', 'Connection does not exist');
    if (!force && record.state === 'HEALTHY') return freezeDeep({ ok: true, refreshed: false, state: record.state });
    if (!this.refreshHandler) return freezeDeep({ ok: false, refreshed: false, code: 'refresh_not_configured', state: record.state });
    const result = await this.refreshHandler({ record: safeSnapshot(record) });
    if (!result || result.ok !== true) {
      if (result && (result.reauthRequired || result.code === 'invalid_grant')) this._transition(record, 'REAUTH_REQUIRED');
      else if (record.state === 'HEALTHY' || record.state === 'CONNECTED_UNVERIFIED') this._transition(record, 'DEGRADED');
      record.updatedAtMs = this.now();
      await this.repository.put(record);
      return freezeDeep({ ok: false, refreshed: false, code: result && result.code || 'refresh_failed', state: record.state });
    }
    if (record.state === 'EXPIRED' || record.state === 'DEGRADED') this._transition(record, 'CONNECTED_UNVERIFIED');
    record.updatedAtMs = this.now();
    await this.repository.put(record);
    return freezeDeep({ ok: true, refreshed: true, state: record.state, requiresHealthCheck: true });
  }

  async revoke({ key, caller }) {
    return this._clearConnection({ key, caller, providerAction: 'revoke' });
  }

  async disconnect({ key, caller }) {
    return this._clearConnection({ key, caller, providerAction: 'disconnect' });
  }

  async _clearConnection({ key, caller, providerAction }) {
    const ref = this._key(key);
    this._assertAccess(ref.value, caller);
    const provider = this._provider(ref.value);
    const record = await this._record(ref);
    if (!record) return freezeDeep({ ok: true, state: 'DISCONNECTED', alreadyDisconnected: true });
    if (record.state === 'DISCONNECTED') return freezeDeep({ ok: true, state: 'DISCONNECTED', alreadyDisconnected: true });
    if (record.state !== 'DISCONNECTING') this._transition(record, 'DISCONNECTING');
    record.updatedAtMs = this.now();
    await this.repository.put(record);
    let providerResult = { ok: true, skipped: providerAction === 'disconnect' || !provider.revoke.supported };
    if (providerAction === 'revoke' && provider.revoke.supported && this.revokeHandler) {
      providerResult = await this.revokeHandler({ provider, record: safeSnapshot(record) });
    }
    record.state = 'DISCONNECTED';
    record.explicitDisconnect = true;
    record.health = { status: 'UNKNOWN' };
    record.grantedScopes = [];
    record.requestedScopes = [];
    record.updatedAtMs = this.now();
    record.version += 1;
    await this.repository.put(record);
    return freezeDeep({
      ok: true,
      state: 'DISCONNECTED',
      providerRevoked: providerResult.ok === true,
      providerRevokeCode: providerResult.ok === true ? undefined : 'provider_revoke_failed_local_cleanup_completed',
    });
  }
}

module.exports = {
  CONNECTION_STATES,
  HEALTH_STATUSES,
  ConnectionManager,
  ConnectionManagerError,
  InMemoryConnectionRepository,
  canonicalKey,
  hashConnectionKey,
  validateConnectionKey,
};
