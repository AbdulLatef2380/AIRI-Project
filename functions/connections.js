'use strict';

const { onCall, HttpsError } = require('firebase-functions/v2/https');
const { getFirestore } = require('firebase-admin/firestore');
const { PROVIDERS } = require('./broker/providers');
const { createProviderAdapterRegistry } = require('./broker/registry');
const {
  ConnectionManager,
  ConnectionManagerError,
} = require('./broker/connection-manager');
const { FirestoreConnectionRepository } = require('./broker/connection-store');
const { createProjectMembershipRepository } = require('./membership/project-membership');

const db = getFirestore();
const registry = createProviderAdapterRegistry(Object.values(PROVIDERS));
const membership = createProjectMembershipRepository(db);
const repository = new FirestoreConnectionRepository(db);

function input(request) {
  return request.data && typeof request.data === 'object' ? request.data : {};
}

function requireAuth(request) {
  const uid = request.auth && request.auth.uid;
  if (typeof uid !== 'string' || !uid) throw new HttpsError('unauthenticated', 'Sign in first');
  if (!request.app) throw new HttpsError('failed-precondition', 'App Check is required');
  return uid;
}

function key(data, uid) {
  const value = {
    subjectUid: uid,
    serverProjectId: data.serverProjectId,
    providerId: data.provider,
    connectionId: data.connectionId,
  };
  if (Object.values(value).some((item) => typeof item !== 'string' || !item)) {
    throw new HttpsError('invalid-argument', 'serverProjectId, provider and connectionId are required');
  }
  return value;
}

function actionFor(operation) {
  if (operation === 'revoke' || operation === 'disconnect') return 'delete';
  if (operation === 'begin' || operation === 'complete') return 'write';
  return 'read';
}

async function authorize(keyValue, caller) {
  const uid = caller && caller.uid;
  const operation = caller && caller.operation;
  if (typeof uid !== 'string' || uid !== keyValue.subjectUid) return false;
  const decision = await membership.authorize({
    uid,
    projectId: keyValue.serverProjectId,
    provider: keyValue.providerId,
    connectionId: keyValue.connectionId,
    action: actionFor(operation),
  });
  // Personal connection records are bound to the authenticated subject. A project
  // membership never becomes an implicit right to use another user's credential.
  return decision !== null && decision.uid === keyValue.subjectUid;
}

const manager = new ConnectionManager({
  registry,
  repository,
  authorize,
});

function mapError(error) {
  if (error && error.name === 'HttpsError') throw error;
  if (error instanceof ConnectionManagerError) {
    const code = {
      connection_forbidden: 'permission-denied',
      provider_not_enabled: 'failed-precondition',
      provider_not_registered: 'not-found',
      invalid_scope_request: 'invalid-argument',
      invalid_storage_mode: 'invalid-argument',
      invalid_connection_key: 'invalid-argument',
      connection_not_found: 'not-found',
      connection_busy: 'aborted',
      connection_conflict: 'aborted',
      authorization_session_invalid: 'failed-precondition',
      connection_not_authorizing: 'failed-precondition',
      storage_mode_unavailable: 'failed-precondition',
    }[error.code] || 'failed-precondition';
    throw new HttpsError(code, error.code);
  }
  console.error('connection_manager_callable_failed', { code: error && error.code });
  throw new HttpsError('internal', 'internal');
}

function managed(handler) {
  return onCall({ enforceAppCheck: true, timeoutSeconds: 30, memory: '256MiB', maxInstances: 20 }, async (request) => {
    try { return await handler(request); } catch (error) { return mapError(error); }
  });
}

exports.connectionBeginAuthorization = managed(async (request) => {
  const uid = requireAuth(request);
  const data = input(request);
  const connectionKey = key(data, uid);
  if (!Array.isArray(data.requestedScopes) || typeof data.mode !== 'string') {
    throw new HttpsError('invalid-argument', 'mode and requestedScopes are required');
  }
  if (!(await authorize(connectionKey, { uid, operation: 'begin' }))) throw new HttpsError('permission-denied', 'Project membership is required');
  return manager.beginAuthorization({ key: connectionKey, requestedScopes: data.requestedScopes, mode: data.mode, caller: { uid, operation: 'begin' } });
});

exports.connectionCompleteAuthorization = managed(async (request) => {
  const uid = requireAuth(request);
  const data = input(request);
  const connectionKey = key(data, uid);
  if (typeof data.sessionId !== 'string' || !Array.isArray(data.grantedScopes)) {
    throw new HttpsError('invalid-argument', 'sessionId and grantedScopes are required');
  }
  if (!(await authorize(connectionKey, { uid, operation: 'complete' }))) throw new HttpsError('permission-denied', 'Project membership is required');
  const callback = data.callback && typeof data.callback === 'object' ? {
    providerSubject: data.callback.providerSubject,
    providerTenant: data.callback.providerTenant,
    providerResourceId: data.callback.providerResourceId,
  } : {};
  return manager.completeAuthorization({ key: connectionKey, sessionId: data.sessionId, callback, grantedScopes: data.grantedScopes, caller: { uid, operation: 'complete' } });
});

exports.connectionStatus = managed(async (request) => {
  const uid = requireAuth(request);
  const connectionKey = key(input(request), uid);
  if (!(await authorize(connectionKey, { uid, operation: 'status' }))) throw new HttpsError('permission-denied', 'Project membership is required');
  return manager.get({ key: connectionKey, caller: { uid, operation: 'status' } });
});

exports.connectionRevoke = managed(async (request) => {
  const uid = requireAuth(request);
  const connectionKey = key(input(request), uid);
  if (!(await authorize(connectionKey, { uid, operation: 'revoke' }))) throw new HttpsError('permission-denied', 'Delete permission is required');
  return manager.revoke({ key: connectionKey, caller: { uid, operation: 'revoke' } });
});

exports.connectionDisconnect = managed(async (request) => {
  const uid = requireAuth(request);
  const connectionKey = key(input(request), uid);
  if (!(await authorize(connectionKey, { uid, operation: 'disconnect' }))) throw new HttpsError('permission-denied', 'Delete permission is required');
  return manager.disconnect({ key: connectionKey, caller: { uid, operation: 'disconnect' } });
});
