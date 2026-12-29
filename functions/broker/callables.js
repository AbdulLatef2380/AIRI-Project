'use strict';
const { onCall, HttpsError } = require('firebase-functions/v2/https');
const { defineSecret } = require('firebase-functions/params');
const logger = require('firebase-functions/logger');
const { getFirestore } = require('firebase-admin/firestore');
const { PROVIDERS } = require('./providers');
const { createBroker } = require('./core');
const { createStore, firestoreKv } = require('./store');
const { createProjectMembershipRepository } = require('../membership/project-membership');
const { blockedRequestedProviders, parseRequestedProviderIds, selectEnabledProviders } = require('./release-policy');

const REQUESTED = parseRequestedProviderIds(process.env.BROKER_ENABLED_PROVIDERS || '');
const ENABLED = selectEnabledProviders(PROVIDERS, REQUESTED);
const BLOCKED_REQUESTED = blockedRequestedProviders(PROVIDERS, REQUESTED);
const envName = (id, suffix) => `BROKER_${id.toUpperCase()}_${suffix}`;
const SECRETS = Object.fromEntries(ENABLED.map((id) => [id, defineSecret(envName(id, 'CLIENT_SECRET'))]));
const HOST = (process.env.BROKER_APP_LINK_HOST || '').trim().toLowerCase();
const HOST_RE = /^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$/;
if (BLOCKED_REQUESTED.length) logger.error('broker_provider_release_blocked', { providers: BLOCKED_REQUESTED });
let instance = null;
const db = getFirestore();
const membership = createProjectMembershipRepository(db);
function broker() {
  if (!instance) instance = createBroker({
    providers: PROVIDERS, enabledProviders: ENABLED,
    getClientId: (id) => (process.env[envName(id, 'CLIENT_ID')] || '').trim(),
    getSecret: (id) => (SECRETS[id] ? SECRETS[id].value() : ''),
    allowedRedirects: () => (HOST_RE.test(HOST) ? [`https://${HOST}/oauth/callback`] : []),
    store: createStore(firestoreKv(db)), log: (entry) => logger.info('broker', entry),
  });
  return instance;
}
const secretList = Object.values(SECRETS);
const baseOptions = { enforceAppCheck: true, cors: false, secrets: secretList, timeoutSeconds: 30, memory: '256MiB', maxInstances: 20 };
function actionFor(method) { return ['brokerRevoke', 'brokerAck'].includes(method) ? 'delete' : 'read'; }
function guarded(method) {
  return async (request) => {
    const uid = request.auth && request.auth.uid;
    if (!uid) throw new HttpsError('unauthenticated', 'Sign in first');
    if (!request.app) throw new HttpsError('failed-precondition', 'App Check is required');
    const data = request.data && typeof request.data === 'object' ? { ...request.data } : {};
    const projectId = data.serverProjectId;
    if (typeof projectId !== 'string' || !projectId) throw new HttpsError('invalid-argument', 'serverProjectId is required');
    const provider = typeof data.provider === 'string' ? data.provider : '';
    const connectionId = typeof data.connectionId === 'string' ? data.connectionId : '';
    const authz = await membership.authorize({ uid, projectId, provider, connectionId, action: actionFor(method) });
    if (!authz) throw new HttpsError('permission-denied', 'Project membership is required');
    // The v2 wire name remains explicit. projectId is retained only as an
    // internal migration alias for older injected core fixtures.
    data.serverProjectId = projectId;
    data.projectId = projectId;
    return broker()[method]({ uid, projectId, authorization: authz }, data);
  };
}
exports.brokerExchange = onCall({ ...baseOptions, consumeAppCheckToken: true }, guarded('exchange'));
exports.brokerRefresh = onCall({ ...baseOptions, consumeAppCheckToken: true }, guarded('refresh'));
exports.brokerRevoke = onCall(baseOptions, guarded('revoke'));
exports.brokerAck = onCall(baseOptions, guarded('ack'));
