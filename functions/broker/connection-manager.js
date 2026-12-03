'use strict';

/** Metadata-only lifecycle orchestration. Provider calls and secret handling are injected. */

const crypto = require('node:crypto');
const { STORAGE_MODES } = require('./registry');
const { InMemoryConnectionRepository } = require('./connection-store');

const CONNECTION_STATES = Object.freeze([
  'DISCONNECTED', 'AUTHORIZING', 'CONNECTED_UNVERIFIED', 'HEALTHY', 'DEGRADED',
  'EXPIRED', 'REAUTH_REQUIRED', 'REVOKED', 'ERROR', 'DISCONNECTING',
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
  DISCONNECTING: ['DISCONNECTED', 'ERROR'],
});

class ConnectionManagerError extends Error {
  constructor(code, message, details = {}) {
    super(message);
    this.name = 'ConnectionManagerError';
    this.code = code;
    this.details = details;
  }
}

const isNonEmptyString = (value) => typeof value === 'string' && value.trim().length > 0;
const clone = (value) => JSON.parse(JSON.stringify(value));
function freezeDeep(value) {
  if (value === null || typeof value !== 'object') return value;
  for (const child of Object.values(value)) freezeDeep(child);
  return Object.freeze(value);
}
function safeCode(value) {
  return typeof value === 'string' && /^[a-z0-9][a-z0-9_.-]{0,63}$/i.test(value) ? value : undefined;
}
function validateConnectionKey(key) {
  if (!key || typeof key !== 'object') throw new ConnectionManagerError('invalid_connection_key', 'Connection key is required');
  const subjectUid = key.subjectUid ?? key.airiUserId;
  const serverProjectId = key.serverProjectId ?? key.projectId;
  for (const [field, value] of [['subjectUid', subjectUid], ['serverProjectId', serverProjectId], ['providerId', key.providerId], ['connectionId', key.connectionId]]) {
    if (!isNonEmptyString(value)) throw new ConnectionManagerError('invalid_connection_key', `${field} is required`, { field });
    if (value.length > 128) throw new ConnectionManagerError('invalid_connection_key', `${field} exceeds maximum length`, { field });
  }
  if (/\s/.test(key.connectionId) || /[\\/]/.test(key.connectionId)) {
    throw new ConnectionManagerError('invalid_connection_id', 'connectionId must be opaque and path-safe');
  }
  return {
    subjectUid, serverProjectId,
    // Compatibility aliases for existing repository records and injected authorizers.
    airiUserId: subjectUid, projectId: serverProjectId,
    providerId: key.providerId, connectionId: key.connectionId,
  };
}
function canonicalKey(key) {
  return [key.subjectUid ?? key.airiUserId, key.serverProjectId ?? key.projectId, key.providerId, key.connectionId]
    .map((part) => `${part.length}:${part}`).join('|');
}
function hashConnectionKey(key) {
  return crypto.createHash('sha256').update(canonicalKey(key)).digest('hex');
}
function unique(values) { return [...new Set((values || []).filter(isNonEmptyString))]; }
function safeSnapshot(record) {
  const snapshot = clone(record);
  for (const field of ['token', 'accessToken', 'refreshToken', 'authorizationCode', 'code', 'secret', 'clientSecret', 'rawError']) delete snapshot[field];
  return freezeDeep(snapshot);
}

class ConnectionManager {
  constructor({
    registry,
    repository,
    now = () => Date.now(),
    idGenerator = () => crypto.randomBytes(18).toString('base64url'),
    authorize = null,
    healthChecker = null,
    refreshHandler = null,
    revokeHandler = null,
    exchangeHandler = null,
    accessTokenHandler = null,
    vault = null,
  } = {}) {
    if (!registry || typeof registry.get !== 'function' || typeof registry.validateScopeRequest !== 'function') {
      throw new TypeError('ConnectionManager requires a ProviderAdapterRegistry');
    }
    const isDeployedFunction = Boolean(process.env.K_SERVICE || process.env.FUNCTION_TARGET || process.env.NODE_ENV === 'production');
    if (!repository && isDeployedFunction) {
      throw new TypeError('ConnectionManager requires a durable repository in production');
    }
    if (typeof authorize !== 'function') {
      throw new TypeError('ConnectionManager requires a trusted project-membership authorizer');
    }
    repository = repository || new InMemoryConnectionRepository();
    for (const method of ['get', 'beginAuthorization', 'compareAndSet', 'consumeAuthorizationSession']) {
      if (!repository || typeof repository[method] !== 'function') throw new TypeError(`Connection repository requires ${method}`);
    }
    this.registry = registry;
    this.repository = repository;
    this.now = now;
    this.idGenerator = idGenerator;
    this.authorize = authorize;
    this.healthChecker = healthChecker;
    this.refreshHandler = refreshHandler;
    this.revokeHandler = revokeHandler;
    this.exchangeHandler = exchangeHandler;
    this.accessTokenHandler = accessTokenHandler;
    this.vault = vault;
  }

  _key(key) {
    const normalized = validateConnectionKey(key);
    return { value: normalized, hash: hashConnectionKey(normalized) };
  }
  async _assertAccess(key, caller) {
    let decision;
    try {
      decision = await this.authorize(key, caller);
    } catch (_) {
      throw new ConnectionManagerError('connection_forbidden', 'Caller is not authorized for this connection');
    }
    if (decision !== true) throw new ConnectionManagerError('connection_forbidden', 'Caller is not authorized for this connection');
  }
  _provider(key) {
    const provider = this.registry.get(key.providerId);
    if (!provider) throw new ConnectionManagerError('provider_not_registered', `Provider is not registered: ${key.providerId}`);
    if (!provider.enabledInRelease || !['DEVICE_VERIFIED', 'ENABLED'].includes(provider.evidenceStatus)) {
      throw new ConnectionManagerError('provider_not_enabled', `Provider is not enabled: ${key.providerId}`);
    }
    return provider;
  }
  async _record(ref) { return this.repository.get(ref.hash); }
  _transition(record, nextState) {
    if (record.state === nextState) return;
    if (!(TRANSITIONS[record.state] || []).includes(nextState)) {
      throw new ConnectionManagerError('invalid_state_transition', `${record.state} cannot transition to ${nextState}`, { from: record.state, to: nextState });
    }
    record.state = nextState;
  }
  async _persist(before, after, type, code) {
    after.version = (before ? before.version : 0) + 1;
    after.updatedAtMs = this.now();
    const event = {
      keyHash: after.keyHash,
      version: after.version,
      type,
      fromState: before ? before.state : undefined,
      toState: after.state,
      atMs: after.updatedAtMs,
      safeCode: safeCode(code),
    };
    const saved = await this.repository.compareAndSet(after, before.version, event);
    if (!saved) throw new ConnectionManagerError('connection_conflict', 'Connection changed during this operation; retry from the latest state');
  }

  async beginAuthorization({ key, requestedScopes, mode, caller }) {
    const ref = this._key(key);
    await this._assertAccess(ref.value, caller);
    const provider = this._provider(ref.value);
    if (!STORAGE_MODES.includes(mode)) throw new ConnectionManagerError('invalid_storage_mode', `Unknown storage mode: ${mode}`);
    const scopeValidation = this.registry.validateScopeRequest(ref.value.providerId, requestedScopes);
    if (!scopeValidation.ok) throw new ConnectionManagerError('invalid_scope_request', 'Requested scopes are not allowed', scopeValidation);
    if (mode === 'SERVER_VAULT' && (!this.vault || typeof this.vault.put !== 'function' ||
        typeof this.vault.get !== 'function' || typeof this.vault.clear !== 'function')) {
      throw new ConnectionManagerError('storage_mode_unavailable', 'Server-side vault is not configured');
    }
    if (mode === 'SERVER_VAULT' && provider.tokenPolicy && provider.tokenPolicy.refresh === 'NONE') {
      throw new ConnectionManagerError('storage_mode_unavailable', 'Server-side vault requires a refreshable provider credential');
    }
    if (mode !== 'DEVICE_HPKE' && mode !== 'SERVER_VAULT') {
      throw new ConnectionManagerError('invalid_storage_mode', `Unknown storage mode: ${mode}`);
    }

    const existing = await this._record(ref);
    if (existing && existing.explicitDisconnect === true && existing.state === 'ERROR') {
      throw new ConnectionManagerError('vault_cleanup_required', 'Retry local credential cleanup before creating a new connection');
    }
    if (existing && !['DISCONNECTED', 'DEGRADED', 'EXPIRED', 'REAUTH_REQUIRED', 'REVOKED', 'ERROR'].includes(existing.state)) {
      throw new ConnectionManagerError('connection_busy', `Cannot authorize from ${existing.state}`);
    }
    const now = this.now();
    const sessionId = this.idGenerator();
    const record = {
      keyHash: ref.hash,
      subjectUid: ref.value.subjectUid,
      serverProjectId: ref.value.serverProjectId,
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
      connectionClass: caller && caller.connectionClass === 'PROJECT_SHARED_CONNECTION'
        ? 'PROJECT_SHARED_CONNECTION' : 'PERSONAL_USER_CONNECTION',
      ownerUid: ref.value.subjectUid,
      sharingPolicy: caller && caller.connectionClass === 'PROJECT_SHARED_CONNECTION' && caller.sharingPolicy
        ? { roles: unique(caller.sharingPolicy.roles), scopes: unique(caller.sharingPolicy.scopes) } : undefined,
    };
    const expectedVersion = existing ? existing.version : null;
    const event = { keyHash: ref.hash, version: record.version, type: 'AUTHORIZATION_STARTED', fromState: existing && existing.state, toState: record.state, atMs: now };
    const started = await this.repository.beginAuthorization(record, expectedVersion, sessionId,
      { keyHash: ref.hash, providerId: ref.value.providerId, expiresAtMs: now + 10 * 60 * 1000 }, event);
    if (!started) throw new ConnectionManagerError('connection_conflict', 'Connection changed while authorization was starting');
    return freezeDeep({ sessionId, providerId: ref.value.providerId, authorizationState: 'AUTHORIZING', requestedScopes: record.requestedScopes });
  }

  async completeAuthorization({ key, sessionId, callback = {}, grantedScopes, caller }) {
    const ref = this._key(key);
    await this._assertAccess(ref.value, caller);
    const provider = this._provider(ref.value);
    if (!callback || typeof callback !== 'object') callback = {};
    if (callback.credential !== undefined && (typeof callback.credential !== 'string' || callback.credential.length === 0 || callback.credential.length > 65536)) {
      throw new ConnectionManagerError('invalid_credential', 'Credential is invalid');
    }
    const consumed = await this.repository.consumeAuthorizationSession({
      sessionId, keyHash: ref.hash, providerId: provider.providerId, nowMs: this.now(),
    });
    if (consumed.status !== 'consumed') {
      if (consumed.status === 'expired') {
        const expiredRecord = await this._record(ref);
        if (expiredRecord && expiredRecord.state === 'AUTHORIZING') {
          this._transition(expiredRecord, 'REAUTH_REQUIRED');
          await this._persist({ ...expiredRecord, state: 'AUTHORIZING' }, expiredRecord, 'AUTHORIZATION_EXPIRED', 'authorization_session_expired');
        }
      }
      throw new ConnectionManagerError('authorization_session_invalid', 'Authorization session is invalid or expired');
    }
    const record = await this._record(ref);
    if (!record || record.state !== 'AUTHORIZING') throw new ConnectionManagerError('connection_not_authorizing', 'Connection is not awaiting authorization');
    const scopes = unique(grantedScopes);
    const coverage = this.registry.validateGrantedScopes(ref.value.providerId, record.requestedScopes, scopes);
    if (!coverage.ok) {
      const before = clone(record);
      this._transition(record, 'REAUTH_REQUIRED');
      await this._persist(before, record, 'AUTHORIZATION_REJECTED', 'scope_insufficient');
      throw new ConnectionManagerError('scope_insufficient', 'Provider did not grant the requested scopes', coverage);
    }
    const before = clone(record);
    if (!callback.credential && (callback.authorizationCode || callback.code)) {
      if (typeof this.exchangeHandler !== 'function') throw new ConnectionManagerError('exchange_not_configured', 'Provider exchange is not configured');
      let exchanged;
      try { exchanged = await this.exchangeHandler({ provider, record: safeSnapshot(record), callback }); }
      catch (_) { throw new ConnectionManagerError('provider_exchange_failed', 'Provider exchange failed'); }
      if (!exchanged || typeof exchanged.credential !== 'string' || exchanged.credential.length === 0) {
        throw new ConnectionManagerError('token_response_malformed', 'Provider exchange response is invalid');
      }
      callback.credential = exchanged.credential;
      callback.providerSubject = callback.providerSubject || exchanged.providerSubject;
      callback.providerTenant = callback.providerTenant || exchanged.providerTenant;
      callback.providerResourceId = callback.providerResourceId || exchanged.providerResourceId;
    }
    if (record.tokenStorageMode === 'SERVER_VAULT') {
      if (typeof callback.credential !== 'string') {
        throw new ConnectionManagerError('credential_required', 'A credential is required for server vault storage');
      }
      try {
        await this.vault.put(ref.value, callback.credential);
      } catch (_) {
        this._transition(record, 'ERROR');
        await this._persist(before, record, 'AUTHORIZATION_VAULT_FAILED', 'vault_write_failed');
        throw new ConnectionManagerError('vault_write_failed', 'Credential could not be stored securely');
      }
    }
    record.grantedScopes = scopes;
    record.providerSubject = isNonEmptyString(callback.providerSubject) ? callback.providerSubject : undefined;
    record.providerTenant = isNonEmptyString(callback.providerTenant) ? callback.providerTenant : undefined;
    record.providerResourceId = isNonEmptyString(callback.providerResourceId) ? callback.providerResourceId : undefined;
    record.health = { status: 'UNKNOWN' };
    this._transition(record, 'CONNECTED_UNVERIFIED');
    await this._persist(before, record, 'AUTHORIZATION_COMPLETED');
    return safeSnapshot(record);
  }

  async get({ key, caller }) {
    const ref = this._key(key);
    await this._assertAccess(ref.value, caller);
    const record = await this._record(ref);
    return record ? safeSnapshot(record) : null;
  }

  async list({ subjectUid, serverProjectId, providerId, connectionId, caller }) {
    if (!this.repository || typeof this.repository.list !== 'function') {
      throw new ConnectionManagerError('listing_not_configured', 'Connection listing is not configured');
    }
    const uid = subjectUid || (caller && caller.uid);
    const project = serverProjectId || (caller && caller.serverProjectId);
    if (!isNonEmptyString(uid) || !isNonEmptyString(project)) {
      throw new ConnectionManagerError('invalid_connection_key', 'Connection list scope is required');
    }
    if (!caller || caller.uid !== uid || caller.serverProjectId !== project) {
      throw new ConnectionManagerError('connection_forbidden', 'Caller is not authorized for this connection list');
    }
    const rows = await this.repository.list({ subjectUid: uid, serverProjectId: project, providerId, connectionId });
    return freezeDeep(rows.map(safeSnapshot));
  }

  async healthCheck({ key, force = false, caller }) {
    const ref = this._key(key);
    await this._assertAccess(ref.value, caller);
    const provider = this._provider(ref.value);
    const record = await this._record(ref);
    if (!record) throw new ConnectionManagerError('connection_not_found', 'Connection does not exist');
    if (record.state === 'DISCONNECTING' || record.explicitDisconnect === true) {
      throw new ConnectionManagerError('connection_busy', 'Connection cleanup is in progress');
    }
    if (!force && record.health.expiresAtMs && record.health.expiresAtMs > this.now()) return freezeDeep({ ...record.health, cached: true });
    if (!this.healthChecker) throw new ConnectionManagerError('health_checker_not_configured', 'A provider health checker is required');
    let result;
    try {
      result = await this.healthChecker({ provider, record: safeSnapshot(record) });
    } catch (_) {
      result = { status: 'FAILED', safeCode: 'provider_unavailable' };
    }
    const before = clone(record);
    const healthStatus = HEALTH_STATUSES.includes(result && result.status) ? result.status : 'FAILED';
    record.health = {
      status: healthStatus,
      checkedAtMs: this.now(),
      expiresAtMs: this.now() + (Number.isInteger(result && result.ttlMs) && result.ttlMs > 0 ? result.ttlMs : 60_000),
      safeCode: safeCode(result && result.safeCode),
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
    await this._persist(before, record, 'HEALTH_CHECKED', record.health.safeCode);
    return freezeDeep({ ...record.health, state: record.state, cached: false });
  }

  async requireHealthy({ key, action, caller }) {
    const ref = this._key(key);
    await this._assertAccess(ref.value, caller);
    this._provider(ref.value);
    const current = await this._record(ref);
    const snapshot = current ? safeSnapshot(current) : null;
    if (!snapshot) throw new ConnectionManagerError('connection_not_found', 'Connection does not exist');
    if (snapshot.state !== 'HEALTHY' || snapshot.health.status !== 'HEALTHY') {
      throw new ConnectionManagerError('connection_not_healthy', 'Connection must pass a health check before execution', { state: snapshot.state });
    }
    const requiredScopes = unique(action && action.requiredScopes);
    const coverage = this.registry.validateGrantedScopes(snapshot.providerId, requiredScopes, snapshot.grantedScopes);
    if (!coverage.ok) throw new ConnectionManagerError('scope_insufficient', 'Connection lacks scopes for this action', coverage);
    return freezeDeep({
      type: 'AIRI_ACCESS_HANDLE', keyHash: snapshot.keyHash, connectionId: snapshot.connectionId,
      providerId: snapshot.providerId, tokenStorageMode: snapshot.tokenStorageMode, version: snapshot.version,
    });
  }

  async refreshIfNeeded({ key, force = false, caller, context = {} }) {
    const ref = this._key(key);
    await this._assertAccess(ref.value, caller);
    this._provider(ref.value);
    const record = await this._record(ref);
    if (!record) throw new ConnectionManagerError('connection_not_found', 'Connection does not exist');
    if (record.state === 'DISCONNECTING' || record.explicitDisconnect === true) {
      throw new ConnectionManagerError('connection_busy', 'Connection cleanup is in progress');
    }
    if (!force && record.state === 'HEALTHY') return freezeDeep({ ok: true, refreshed: false, state: record.state });
    if (!this.refreshHandler) return freezeDeep({ ok: false, refreshed: false, code: 'refresh_not_configured', state: record.state });
    const result = await this.refreshHandler({ record: safeSnapshot(record), context });
    const before = clone(record);
    if (!result || result.ok !== true) {
      if (result && (result.reauthRequired || result.code === 'invalid_grant')) {
        let cleared = result.credentialCleanupCompleted === true || record.tokenStorageMode !== 'SERVER_VAULT';
        if (!cleared && record.tokenStorageMode === 'SERVER_VAULT' && this.vault && typeof this.vault.clear === 'function') {
          try { await this.vault.clear(ref.value); cleared = true; } catch (_) { cleared = false; }
        }
        if (cleared) this._transition(record, 'REAUTH_REQUIRED');
        else {
          // A failed invalid_grant/ambiguous rotation with an uncleared
          // server credential must not look like a normal reauth state. Keep
          // the connection unusable and require an explicit cleanup retry.
          record.explicitDisconnect = true;
          record.health = { status: 'UNKNOWN' };
          record.grantedScopes = [];
          record.requestedScopes = [];
          this._transition(record, 'ERROR');
        }
      }
      else if (record.state === 'HEALTHY' || record.state === 'CONNECTED_UNVERIFIED') this._transition(record, 'DEGRADED');
      await this._persist(before, record, 'REFRESH_FAILED', safeCode(result && result.code));
      return freezeDeep({ ok: false, refreshed: false, code: result && result.code || 'refresh_failed', state: record.state });
    }
    if (record.state === 'EXPIRED' || record.state === 'DEGRADED') this._transition(record, 'CONNECTED_UNVERIFIED');
    await this._persist(before, record, 'REFRESH_SUCCEEDED');
    return freezeDeep({ ok: true, refreshed: true, state: record.state, requiresHealthCheck: true });
  }

  async revoke({ key, caller }) { return this._clearConnection({ key, caller, providerAction: 'revoke' }); }
  async disconnect({ key, caller }) { return this._clearConnection({ key, caller, providerAction: 'disconnect' }); }

  async accessToken({ key, action = {}, caller, context = {} }) {
    const accessHandle = await this.requireHealthy({ key, action, caller });
    if (typeof this.accessTokenHandler !== 'function') {
      throw new ConnectionManagerError('access_token_not_configured', 'Access token delivery is not configured');
    }
    const ref = this._key(key);
    const record = await this._record(ref);
    let result;
    try {
      result = await this.accessTokenHandler({ record: safeSnapshot(record), accessHandle, action, context });
    } catch (_) {
      throw new ConnectionManagerError('provider_unavailable', 'Access token could not be issued');
    }
    if (!result || typeof result !== 'object' || result.accessToken !== undefined || result.refreshToken !== undefined) {
      throw new ConnectionManagerError('token_response_malformed', 'Access token handler returned an unsafe response');
    }
    return freezeDeep({ ...result, type: 'AIRI_ACCESS_TOKEN_RESULT' });
  }

  async _clearConnection({ key, caller, providerAction }) {
    const ref = this._key(key);
    await this._assertAccess(ref.value, caller);
    // Local disconnect/revoke cleanup must remain possible when an adapter is disabled or absent.
    const provider = this.registry.get(ref.value.providerId);
    const record = await this._record(ref);
    if (!record || record.state === 'DISCONNECTED') return freezeDeep({ ok: true, state: 'DISCONNECTED', alreadyDisconnected: true });
    if (record.state === 'DISCONNECTING') throw new ConnectionManagerError('connection_busy', 'Connection cleanup is already in progress');
    const beforeDisconnecting = clone(record);
    this._transition(record, 'DISCONNECTING');
    await this._persist(beforeDisconnecting, record, 'DISCONNECT_STARTED');

    const providerMayRevoke = Boolean(provider && provider.enabledInRelease &&
      ['DEVICE_VERIFIED', 'ENABLED'].includes(provider.evidenceStatus) && provider.revoke && provider.revoke.supported);
    let providerResult = { ok: false, skipped: providerAction === 'disconnect' || !providerMayRevoke };
    if (providerAction === 'revoke' && providerMayRevoke) {
      if (!this.revokeHandler) providerResult = { ok: false, skipped: false };
      else {
        try {
          const result = await this.revokeHandler({ provider, record: safeSnapshot(record) });
          providerResult = result && result.ok === true ? { ok: true } : { ok: false };
        } catch (_) {
          // Provider exception details are neither persisted nor returned; local cleanup proceeds.
          providerResult = { ok: false };
        }
      }
    }

    // Remote revocation is best-effort, but local secret deletion is not. Do not
    // transition to DISCONNECTED while a server-held credential may still exist.
    if (record.tokenStorageMode === 'SERVER_VAULT') {
      try {
        if (!this.vault || typeof this.vault.clear !== 'function') throw new Error('vault_clear_unavailable');
        await this.vault.clear(ref.value);
      } catch (_) {
        const failed = await this._record(ref);
        if (failed && failed.state === 'DISCONNECTING') {
          const beforeFailure = clone(failed);
          failed.explicitDisconnect = true;
          this._transition(failed, 'ERROR');
          failed.health = { status: 'UNKNOWN' };
          failed.grantedScopes = [];
          failed.requestedScopes = [];
          await this._persist(beforeFailure, failed, 'LOCAL_CREDENTIAL_CLEAR_FAILED', 'vault_clear_failed');
        }
        throw new ConnectionManagerError('vault_clear_failed', 'Server-held credential could not be deleted; connection remains unavailable');
      }
    }

    const cleanupBefore = await this._record(ref);
    if (!cleanupBefore || cleanupBefore.state !== 'DISCONNECTING') {
      throw new ConnectionManagerError('connection_conflict', 'Connection changed during cleanup; local cleanup was not overwritten');
    }
    const cleaned = clone(cleanupBefore);
    this._transition(cleaned, 'DISCONNECTED');
    cleaned.explicitDisconnect = true;
    cleaned.health = { status: 'UNKNOWN' };
    cleaned.grantedScopes = [];
    cleaned.requestedScopes = [];
    await this._persist(cleanupBefore, cleaned, 'DISCONNECT_COMPLETED', providerResult.ok ? undefined : 'provider_revoke_failed');
    const result = {
      ok: true,
      state: 'DISCONNECTED',
      providerRevoked: providerResult.ok === true,
    };
    if (providerAction === 'revoke' && providerResult.ok !== true) {
      result.providerRevokeCode = providerResult.skipped
        ? 'provider_revoke_not_attempted_local_cleanup_completed'
        : 'provider_revoke_failed_local_cleanup_completed';
    }
    return freezeDeep(result);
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
