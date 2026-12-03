'use strict';

const crypto = require('node:crypto');
const hpke = require('./hpke');
const { sealInfo } = require('./canonical');

const MAX_BODY = 64 * 1024;
const timeoutFetch = async (fetchImpl, url, init, timeoutMs = 15000) => {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try { return await fetchImpl(url, { ...init, signal: controller.signal, redirect: 'error' }); }
  finally { clearTimeout(timer); }
};
const safeToken = (value) => typeof value === 'string' && value.length > 0 && value.length <= 65536;
const tokenString = (value) => Buffer.isBuffer(value) ? value.toString('utf8') : value;
const safeCode = (value) => typeof value === 'string' && /^[a-z0-9][a-z0-9_.-]{0,63}$/i.test(value) ? value : undefined;

function credentials(provider, getClientId, getClientSecret) {
  const clientId = getClientId(provider.providerId) || '';
  const clientSecret = getClientSecret(provider.providerId) || '';
  if (!clientId || (provider.clientAuthentication && provider.clientAuthentication.kind !== 'NONE' && !clientSecret)) return null;
  return { clientId, clientSecret };
}

async function requestToken({ fetchImpl, provider, getClientId, getClientSecret, grantType, params, timeoutMs }) {
  const auth = credentials(provider, getClientId, getClientSecret);
  if (!auth) return { ok: false, code: 'client_misconfigured' };
  const body = new URLSearchParams({ ...params, grant_type: grantType });
  const headers = { Accept: 'application/json', 'Content-Type': 'application/x-www-form-urlencoded' };
  if (provider.clientAuthentication && provider.clientAuthentication.kind === 'BASIC') {
    headers.Authorization = `Basic ${Buffer.from(`${auth.clientId}:${auth.clientSecret}`).toString('base64')}`;
    body.delete('client_id');
  } else {
    body.set('client_id', auth.clientId);
    if (auth.clientSecret) body.set('client_secret', auth.clientSecret);
  }
  let response;
  try { response = await timeoutFetch(fetchImpl, provider.tokenEndpoint, { method: 'POST', headers, body }, timeoutMs || 15000); }
  catch (_) { return { ok: false, code: 'provider_unavailable', retryable: true }; }
  const text = await response.text();
  if (text.length > MAX_BODY) return { ok: false, code: 'token_response_malformed' };
  let json;
  try { json = JSON.parse(text); } catch (_) { return { ok: false, code: 'token_response_malformed' }; }
  if (!response.ok || !json || !safeToken(json.access_token)) {
    const mapped = provider.errorMapVersion ? (json.error === 'invalid_grant' ? 'invalid_grant' : undefined) : undefined;
    return { ok: false, code: mapped || (response.status === 429 || response.status >= 500 ? 'provider_unavailable' : 'request_rejected'), retryable: response.status === 429 || response.status >= 500 };
  }
  return { ok: true, accessToken: json.access_token, refreshToken: safeToken(json.refresh_token) ? json.refresh_token : undefined,
    expiresIn: Number.isInteger(json.expires_in) ? json.expires_in : undefined, scope: typeof json.scope === 'string' ? json.scope : undefined };
}

function createConnectionExecution({ fetchImpl = globalThis.fetch, getClientId = () => '', getClientSecret = () => '', vault = null } = {}) {
  const refresh = async ({ provider, record, context = {} }) => {
    const credential = tokenString(record.tokenStorageMode === 'SERVER_VAULT' ? await vault.get(record) : context.credential);
    if (!safeToken(credential)) return { ok: false, code: 'credential_required', reauthRequired: true };
    const result = await requestToken({ fetchImpl, provider, getClientId, getClientSecret, grantType: 'refresh_token',
      params: { refresh_token: credential }, timeoutMs: provider.health && provider.health.timeoutMs });
    if (!result.ok) {
      if (result.code === 'invalid_grant') {
        if (record.tokenStorageMode === 'SERVER_VAULT') await vault.clear(record).catch(() => {});
        return { ...result, reauthRequired: true };
      }
      return result;
    }
    if (record.tokenStorageMode === 'SERVER_VAULT' && result.refreshToken) await vault.put(record, result.refreshToken);
    return { ok: true, refreshed: true, accessToken: result.accessToken, expiresIn: result.expiresIn };
  };

  const health = async ({ provider, record }) => {
    const refreshed = await refresh({ provider, record });
    if (!refreshed.ok || !safeToken(refreshed.accessToken)) {
      return { status: 'FAILED', revoked: refreshed.reauthRequired === true, safeCode: safeCode(refreshed.code) || 'credential_unavailable' };
    }
    const credential = refreshed.accessToken;
    let response;
    try {
      response = await timeoutFetch(fetchImpl, provider.health.endpoint, {
        method: provider.health.method || 'GET', headers: { Accept: 'application/json', Authorization: `Bearer ${credential}` },
      }, provider.health.timeoutMs);
    } catch (_) { return { status: 'FAILED', safeCode: 'provider_unavailable' }; }
    if (provider.health.revokedStatuses.includes(response.status)) return { status: 'FAILED', revoked: true, safeCode: 'reauth_required' };
    if (provider.health.insufficientScopeStatuses.includes(response.status)) return { status: 'DEGRADED', insufficientScope: true, safeCode: 'scope_insufficient' };
    return { status: provider.health.successStatuses.includes(response.status) ? 'HEALTHY' : 'FAILED', safeCode: provider.health.successStatuses.includes(response.status) ? 'probe_ok' : 'provider_request_rejected' };
  };

  const revoke = async ({ provider, record }) => {
    if (!provider.revoke || !provider.revoke.supported || !provider.revocationEndpoint) return { ok: false, skipped: true };
    const credential = record.tokenStorageMode === 'SERVER_VAULT' && vault ? tokenString(await vault.get(record)) : null;
    if (!safeToken(credential)) return { ok: false };
    const auth = credentials(provider, getClientId, getClientSecret);
    if (!auth) return { ok: false };
    const body = new URLSearchParams({ token: credential });
    const headers = { Accept: 'application/json', 'Content-Type': 'application/x-www-form-urlencoded' };
    if (provider.clientAuthentication && provider.clientAuthentication.kind === 'BASIC') headers.Authorization = `Basic ${Buffer.from(`${auth.clientId}:${auth.clientSecret}`).toString('base64')}`;
    else { body.set('client_id', auth.clientId); body.set('client_secret', auth.clientSecret); }
    try {
      const response = await timeoutFetch(fetchImpl, provider.revocationEndpoint, { method: 'POST', headers, body }, 15000);
      return { ok: response.ok };
    } catch (_) { return { ok: false }; }
  };

  const accessToken = async ({ provider, record, context = {} }) => {
    const result = await refresh({ provider, record, context });
    if (!result.ok) throw new Error(result.code || 'provider_unavailable');
    if (!safeToken(context.devicePublicKey) || !safeToken(context.operationId)) throw new Error('device_binding_required');
    const fingerprint = crypto.createHash('sha256').update(String(context.credential || record.keyHash)).digest('hex');
    const info = sealInfo({ kind: 'accessToken', uid: record.subjectUid, serverProjectId: record.serverProjectId, provider: record.providerId, connectionId: record.connectionId, operationId: context.operationId, fingerprint });
    const sealed = hpke.seal(Buffer.from(context.devicePublicKey, 'base64url'), info, Buffer.from(JSON.stringify({ access_token: result.accessToken, expires_in: result.expiresIn }), 'utf8')).toString('base64url');
    return { sealed, suite: hpke.SUITE, operationId: context.operationId };
  };

  const exchange = async ({ provider, callback }) => {
    const result = await requestToken({ fetchImpl, provider, getClientId, getClientSecret, grantType: 'authorization_code',
      params: { code: callback.authorizationCode || callback.code, redirect_uri: callback.redirectUri || '' }, timeoutMs: provider.health && provider.health.timeoutMs });
    if (!result.ok) throw new Error(safeCode(result.code) || 'provider_exchange_failed');
    if (!result.refreshToken) throw new Error('token_response_malformed');
    return { credential: result.refreshToken, providerSubject: callback.providerSubject };
  };
  return { exchange, refresh, health, revoke, accessToken };
}

module.exports = { createConnectionExecution };
