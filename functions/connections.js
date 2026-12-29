'use strict';

const { onCall, HttpsError } = require('firebase-functions/v2/https');
const { defineSecret } = require('firebase-functions/params');
const { getFirestore } = require('firebase-admin/firestore');
const { PROVIDERS } = require('./broker/providers');
const { createProviderAdapterRegistry, fromLegacyProviderSpec } = require('./broker/registry');
const { ConnectionManager, ConnectionManagerError, hashConnectionKey } = require('./broker/connection-manager');
const { FirestoreConnectionRepository } = require('./broker/connection-store');
const { createProjectMembershipRepository } = require('./membership/project-membership');
const { createGcpSecretVault } = require('./broker/secret-vault');
const { createConnectionExecution } = require('./broker/connection-execution');
const { createQuotaPolicy } = require('./broker/quotas');

const db = getFirestore();
const repository = new FirestoreConnectionRepository(db);
const membership = createProjectMembershipRepository(db);
const projectId = process.env.GCLOUD_PROJECT || process.env.GCP_PROJECT || '';
const vault = projectId ? createGcpSecretVault({ projectId }) : null;
const clientSecrets = Object.fromEntries(Object.keys(PROVIDERS).map((id) => [id, defineSecret(`BROKER_${id.toUpperCase()}_CLIENT_SECRET`)]));
const registrySpecs = Object.entries(PROVIDERS).map(([id, legacy]) => {
  const converted = fromLegacyProviderSpec(id, legacy);
  return { ...converted, officialDocs: legacy.officialDocs || converted.officialDocs, evidenceStatus: legacy.evidenceStatus || converted.evidenceStatus,
    enabledInRelease: legacy.enabledInRelease === true, health: { ...converted.health, endpoint: legacy.healthUrl || converted.health.endpoint } };
});
const registry = createProviderAdapterRegistry(registrySpecs);
const execution = createConnectionExecution({ getClientId: (id) => (process.env[`BROKER_${id.toUpperCase()}_CLIENT_ID`] || '').trim(), getClientSecret: (id) => clientSecrets[id] ? clientSecrets[id].value() : '', vault });
// Process-local admission control is intentionally conservative. Firestore-backed
// broker rate counters remain the cross-instance source of truth for refresh paths;
// this guard provides bounded backpressure before a callable starts expensive work.
const quotaPolicy = createQuotaPolicy();

function input(request) { return request.data && typeof request.data === 'object' ? request.data : {}; }
function requireAuth(request) { const uid = request.auth && request.auth.uid; if (typeof uid !== 'string' || !uid) throw new HttpsError('unauthenticated', 'Sign in first'); if (!request.app) throw new HttpsError('failed-precondition', 'App Check is required'); return uid; }
function bounded(value, name) { if (typeof value !== 'string' || value.length === 0 || value.length > 128 || /[\\/\s]/.test(value)) throw new HttpsError('invalid-argument', `${name} is invalid`); return value; }
function key(data, uid) { return { subjectUid: uid, serverProjectId: bounded(data.serverProjectId, 'serverProjectId'), providerId: bounded(data.provider, 'provider'), connectionId: bounded(data.connectionId, 'connectionId') }; }
function actionFor(operation) { return ['revoke', 'disconnect'].includes(operation) ? 'delete' : ['begin', 'complete', 'refresh'].includes(operation) ? 'write' : 'read'; }
async function authorize(keyValue, caller) {
  if (!caller || typeof caller.uid !== 'string') return false;
  const decision = await membership.authorize({ uid: caller.uid, projectId: keyValue.serverProjectId, provider: keyValue.providerId, connectionId: keyValue.connectionId, action: actionFor(caller.operation) });
  if (!decision) return false;
  if (caller.uid === keyValue.subjectUid) return true;
  const record = await repository.get(hashConnectionKey(keyValue));
  if (!record || record.connectionClass !== 'PROJECT_SHARED_CONNECTION' || record.ownerUid !== keyValue.subjectUid) return false;
  const policy = record.sharingPolicy || {};
  if (!Array.isArray(policy.roles) || !policy.roles.includes(decision.role)) return false;
  return !Array.isArray(caller.requiredScopes) || caller.requiredScopes.every((scope) => Array.isArray(policy.scopes) && policy.scopes.includes(scope));
}

const manager = new ConnectionManager({ registry, repository, authorize, vault, healthChecker: execution.health, refreshHandler: execution.refresh, revokeHandler: execution.revoke, exchangeHandler: execution.exchange, accessTokenHandler: execution.accessToken });
function mapError(error) {
  if (error instanceof HttpsError || (error && error.name === 'HttpsError')) throw error;
  if (error instanceof ConnectionManagerError) {
    // Keep this map exhaustive for ConnectionManagerError codes. Returning the stable
    // domain code as the message is intentional: provider text and stack details must
    // never cross the callable boundary.
    const code = {
      connection_forbidden: 'permission-denied',
      provider_not_enabled: 'failed-precondition',
      provider_not_registered: 'not-found',
      invalid_scope_request: 'invalid-argument',
      invalid_storage_mode: 'invalid-argument',
      invalid_connection_key: 'invalid-argument',
      invalid_connection_id: 'invalid-argument',
      invalid_credential: 'invalid-argument',
      invalid_state_transition: 'failed-precondition',
      connection_not_found: 'not-found',
      connection_busy: 'aborted',
      connection_conflict: 'aborted',
      authorization_session_invalid: 'failed-precondition',
      connection_not_authorizing: 'failed-precondition',
      connection_not_healthy: 'failed-precondition',
      storage_mode_unavailable: 'failed-precondition',
      scope_insufficient: 'failed-precondition',
      credential_required: 'invalid-argument',
      health_checker_not_configured: 'failed-precondition',
      access_token_not_configured: 'failed-precondition',
      provider_unavailable: 'unavailable',
      listing_not_configured: 'failed-precondition',
      exchange_not_configured: 'failed-precondition',
      provider_exchange_failed: 'failed-precondition',
      token_response_malformed: 'failed-precondition',
      vault_write_failed: 'failed-precondition',
      vault_clear_failed: 'failed-precondition',
      vault_cleanup_required: 'failed-precondition',
    }[error.code] || 'failed-precondition';
    throw new HttpsError(code, error.code);
  }
  console.error('connection_manager_callable_failed', { code: error && error.code }); throw new HttpsError('internal', 'internal');
}
function managed(handler, options = {}) { return onCall({ enforceAppCheck: true, cors: false, secrets: Object.values(clientSecrets), timeoutSeconds: 30, memory: '256MiB', maxInstances: 20, ...options }, async (request) => {
  let lease;
  try {
    const uid = requireAuth(request);
    const data = input(request);
    const admission = quotaPolicy.acquire({ subjectId: uid, projectId: data.serverProjectId, providerId: data.provider || 'list', connectionId: data.connectionId || 'callable' });
    if (!admission.ok) throw new HttpsError('resource-exhausted', admission.code);
    lease = admission;
    return await handler(request);
  } catch (error) { return mapError(error); }
  finally { if (lease && typeof lease.release === 'function') lease.release(); }
}); }
async function authorizedKey(request, operation) {
  const uid = requireAuth(request); const data = input(request); const ownKey = key(data, uid);
  const caller = { uid, operation, requiredScopes: Array.isArray(data.requiredScopes) ? data.requiredScopes : undefined };
  if (await authorize(ownKey, caller)) return { uid, data, connectionKey: ownKey, caller };
  if (typeof repository.listProject === 'function') {
    const rows = await repository.listProject({ serverProjectId: ownKey.serverProjectId, providerId: ownKey.providerId, connectionId: ownKey.connectionId });
    for (const row of rows) {
      if (row.connectionClass !== 'PROJECT_SHARED_CONNECTION' || !row.ownerUid) continue;
      const ownerKey = { subjectUid: row.ownerUid, serverProjectId: row.serverProjectId, providerId: row.providerId, connectionId: row.connectionId };
      if (await authorize(ownerKey, caller)) return { uid, data, connectionKey: ownerKey, caller };
    }
  }
  throw new HttpsError('permission-denied', 'Connection access is not permitted');
}

exports.connectionBeginAuthorization = managed(async (request) => { const { uid, data, connectionKey } = await authorizedKey(request, 'begin'); if (!Array.isArray(data.requestedScopes) || data.requestedScopes.some((s) => typeof s !== 'string' || s.length > 128) || typeof data.mode !== 'string') throw new HttpsError('invalid-argument', 'mode and requestedScopes are required'); const caller = { uid, operation: 'begin' }; if (data.connectionClass !== undefined) { if (data.connectionClass !== 'PROJECT_SHARED_CONNECTION' || !data.sharingPolicy || !Array.isArray(data.sharingPolicy.roles) || !Array.isArray(data.sharingPolicy.scopes)) throw new HttpsError('invalid-argument', 'sharing policy is invalid'); caller.connectionClass = data.connectionClass; caller.sharingPolicy = { roles: data.sharingPolicy.roles, scopes: data.sharingPolicy.scopes }; } return manager.beginAuthorization({ key: connectionKey, requestedScopes: data.requestedScopes, mode: data.mode, caller }); });
exports.connectionCompleteAuthorization = managed(async (request) => { const { data, connectionKey, caller } = await authorizedKey(request, 'complete'); if (typeof data.sessionId !== 'string' || !Array.isArray(data.grantedScopes)) throw new HttpsError('invalid-argument', 'sessionId and grantedScopes are required'); const callback = data.callback && typeof data.callback === 'object' ? { credential: data.callback.credential, authorizationCode: data.callback.authorizationCode || data.callback.code, redirectUri: data.callback.redirectUri, codeVerifier: data.callback.codeVerifier, providerSubject: data.callback.providerSubject, providerTenant: data.callback.providerTenant, providerResourceId: data.callback.providerResourceId } : {}; return manager.completeAuthorization({ key: connectionKey, sessionId: data.sessionId, callback, grantedScopes: data.grantedScopes, caller }); });
exports.connectionStatus = managed(async (request) => { const { connectionKey, caller } = await authorizedKey(request, 'status'); return manager.get({ key: connectionKey, caller }); });
exports.connectionHealth = managed(async (request) => { const { data, connectionKey, caller } = await authorizedKey(request, 'health'); return manager.healthCheck({ key: connectionKey, force: data.force === true, caller }); });
exports.connectionRefresh = managed(async (request) => { const { data, connectionKey, caller } = await authorizedKey(request, 'refresh'); return manager.refreshIfNeeded({ key: connectionKey, force: data.force === true, caller, context: { credential: data.credential } }); });
exports.connectionAccessToken = managed(async (request) => { const { data, connectionKey, caller } = await authorizedKey(request, 'accessToken'); const requiredScopes = Array.isArray(data.requiredScopes) ? data.requiredScopes : []; if (requiredScopes.some((scope) => typeof scope !== 'string' || scope.length > 128)) throw new HttpsError('invalid-argument', 'requiredScopes is invalid'); bounded(data.operationId, 'operationId'); bounded(data.devicePublicKey, 'devicePublicKey'); return manager.accessToken({ key: connectionKey, action: { requiredScopes }, caller, context: { credential: data.credential, devicePublicKey: data.devicePublicKey, operationId: data.operationId } }); });
exports.connectionList = managed(async (request) => { const uid = requireAuth(request); const data = input(request); const project = bounded(data.serverProjectId, 'serverProjectId'); const decision = await membership.authorize({ uid, projectId: project, provider: typeof data.provider === 'string' ? data.provider : 'list', connectionId: typeof data.connectionId === 'string' ? data.connectionId : 'list', action: 'read' }); if (!decision) throw new HttpsError('permission-denied', 'Project membership is required'); return manager.list({ subjectUid: uid, serverProjectId: project, providerId: data.provider, connectionId: data.connectionId, caller: { uid, serverProjectId: project } }); });
exports.connectionRevoke = managed(async (request) => { const { connectionKey, caller } = await authorizedKey(request, 'revoke'); return manager.revoke({ key: connectionKey, caller }); });
exports.connectionDisconnect = managed(async (request) => { const { connectionKey, caller } = await authorizedKey(request, 'disconnect'); return manager.disconnect({ key: connectionKey, caller }); });
