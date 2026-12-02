'use strict';
/**
 * Firebase callable wrappers for the generic Broker. Two INDEPENDENT mandatory layers:
 *  - App Check (Play Integrity) proves the call comes from the genuine app on a real device;
 *    exchange/refresh additionally consume the token (replay protection, limited-use tokens).
 *  - Firebase Auth ID token proves which user is calling; every operation is bound to that uid.
 * A call lacking either is rejected before any broker logic runs.
 *
 * Configuration (functions/.env, public values only; secrets live in Secret Manager):
 *   BROKER_ENABLED_PROVIDERS=box,asana        (empty/unset = broker serves nothing)
 *   BROKER_APP_LINK_HOST=<verified https host used for the OAuth App Link>
 *   BROKER_<ID>_CLIENT_ID=<public client id>
 * Secrets: firebase functions:secrets:set BROKER_<ID>_CLIENT_SECRET
 */
const { onCall, HttpsError } = require('firebase-functions/v2/https');
const { defineSecret } = require('firebase-functions/params');
const logger = require('firebase-functions/logger');
const { getFirestore } = require('firebase-admin/firestore');
const { PROVIDERS } = require('./providers');
const { createBroker } = require('./core');
const { createStore, firestoreKv } = require('./store');
const { blockedRequestedProviders, parseRequestedProviderIds, selectEnabledProviders } = require('./release-policy');

const REQUESTED = parseRequestedProviderIds(process.env.BROKER_ENABLED_PROVIDERS || '');
const ENABLED = selectEnabledProviders(PROVIDERS, REQUESTED);
const BLOCKED_REQUESTED = blockedRequestedProviders(PROVIDERS, REQUESTED);
const envName = (id, suffix) => `BROKER_${id.toUpperCase()}_${suffix}`;
const SECRETS = Object.fromEntries(ENABLED.map((id) => [id, defineSecret(envName(id, 'CLIENT_SECRET'))]));
const HOST = (process.env.BROKER_APP_LINK_HOST || '').trim().toLowerCase();
const HOST_RE = /^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$/;

if (BLOCKED_REQUESTED.length) {
  logger.error('broker_provider_release_blocked', { providers: BLOCKED_REQUESTED });
}

let instance = null;
function broker() {
  if (!instance) {
    instance = createBroker({
      providers: PROVIDERS,
      enabledProviders: ENABLED,
      getClientId: (id) => (process.env[envName(id, 'CLIENT_ID')] || '').trim(),
      getSecret: (id) => (SECRETS[id] ? SECRETS[id].value() : ''),
      allowedRedirects: () => (HOST_RE.test(HOST) ? [`https://${HOST}/oauth/callback`] : []),
      store: createStore(firestoreKv(getFirestore())),
      log: (entry) => logger.info('broker', entry),
    });
  }
  return instance;
}

const secretList = Object.values(SECRETS);
const baseOptions = { enforceAppCheck: true, secrets: secretList, timeoutSeconds: 30, memory: '256MiB', maxInstances: 20 };

function guarded(method) {
  return async (request) => {
    const uid = request.auth && request.auth.uid;
    if (!uid) throw new HttpsError('unauthenticated', 'Sign in first');
    if (!request.app) throw new HttpsError('failed-precondition', 'App Check is required');
    return broker()[method]({ uid }, request.data && typeof request.data === 'object' ? request.data : {});
  };
}

exports.brokerExchange = onCall({ ...baseOptions, consumeAppCheckToken: true }, guarded('exchange'));
exports.brokerRefresh = onCall({ ...baseOptions, consumeAppCheckToken: true }, guarded('refresh'));
exports.brokerRevoke = onCall(baseOptions, guarded('revoke'));
exports.brokerAck = onCall(baseOptions, guarded('ack'));
