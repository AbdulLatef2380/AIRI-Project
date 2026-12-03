'use strict';

const crypto = require('node:crypto');
const hpke = require('./hpke');
const { sealInfo } = require('./canonical');

const MAX_BODY = 64 * 1024;
const PKCE_VERIFIER = /^[A-Za-z0-9\-._~]{43,128}$/;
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

function pkceRequiredForRedirect(provider, redirectUri) {
  const kinds = provider.pkceRequiredRedirectKinds || [];
  if (typeof redirectUri !== 'string') return false;
  let url;
  try { url = new URL(redirectUri); } catch (_) { return false; }
  if (kinds.includes('LOOPBACK') && ['localhost', '127.0.0.1', '::1'].includes(url.hostname)) return true;
  return kinds.includes('CUSTOM_SCHEME') && !['http:', 'https:'].includes(url.protocol);
}

async function requestToken({ fetchImpl, provider, getClientId, getClientSecret, grantType, params, timeoutMs, metrics }) {
  const endpoint = grantType === 'refresh_token'
    ? (provider.refreshEndpoint || provider.tokenEndpoint)
    : provider.tokenEndpoint;
  if (typeof endpoint !== 'string' || endpoint.trim() === '') return { ok: false, code: 'provider_not_configured' };
  const auth = credentials(provider, getClientId, getClientSecret);
  if (!auth) return { ok: false, code: 'client_misconfigured' };
  const body = { ...params, grant_type: grantType };
  const headers = { Accept: 'application/json' };
  if (provider.clientAuthentication && provider.clientAuthentication.kind === 'BASIC') {
    headers.Authorization = `Basic ${Buffer.from(`${auth.clientId}:${auth.clientSecret}`).toString('base64')}`;
    delete body.client_id;
  } else {
    body.client_id = auth.clientId;
    if (auth.clientSecret) body.client_secret = auth.clientSecret;
  }
  let payload;
  if (provider.requestFormat === 'json') {
    headers['Content-Type'] = 'application/json';
    payload = JSON.stringify(body);
  } else {
    headers['Content-Type'] = 'application/x-www-form-urlencoded';
    payload = new URLSearchParams(body).toString();
  }
  let response;
  const startedAt = Date.now();
  try { response = await timeoutFetch(fetchImpl, endpoint, { method: 'POST', headers, body: payload }, timeoutMs || 15000); }
  catch (_) { if (metrics && metrics.healthFailure) metrics.healthFailure({ provider: provider.providerId, operation: grantType }); return { ok: false, code: 'provider_unavailable', retryable: true, ambiguous: grantType === 'refresh_token' }; }
  if (metrics && metrics.latency) metrics.latency({ provider: provider.providerId, operation: grantType }, Date.now() - startedAt);
  if (response.status === 429 && metrics && metrics.rateLimited) metrics.rateLimited({ provider: provider.providerId, operation: grantType });
  let text;
  try { text = await response.text(); }
  catch (_) { return { ok: false, code: 'refresh_rotation_outcome_unknown', ambiguous: grantType === 'refresh_token' }; }
  if (text.length > MAX_BODY) return { ok: false, code: 'refresh_rotation_response_unknown', ambiguous: grantType === 'refresh_token' };
  let json;
  try { json = JSON.parse(text); } catch (_) { return { ok: false, code: 'refresh_rotation_response_unknown', ambiguous: grantType === 'refresh_token' }; }
  if (!response.ok || !json || !safeToken(json.access_token)) {
    const mapped = provider.errorMapVersion ? (json && json.error === 'invalid_grant' ? 'invalid_grant' : undefined) : undefined;
    const unavailable = response.status === 429 || response.status >= 500;
    return { ok: false, code: mapped || (unavailable ? 'provider_unavailable' : (grantType === 'refresh_token' ? 'refresh_rotation_response_unknown' : 'token_response_malformed')),
      retryable: unavailable, ambiguous: grantType === 'refresh_token' && (!unavailable && response.status >= 200 && response.status < 300) };
  }
  if (grantType === 'refresh_token' && provider.tokenPolicy && provider.tokenPolicy.preserveRefreshTokenWhenOmitted && !safeToken(json.refresh_token)) {
    json.refresh_token = params.refresh_token;
  }
  return { ok: true, accessToken: json.access_token, refreshToken: safeToken(json.refresh_token) ? json.refresh_token : undefined,
    expiresIn: Number.isInteger(json.expires_in) ? json.expires_in : undefined, scope: typeof json.scope === 'string' ? json.scope : undefined };
}

function createConnectionExecution({ fetchImpl = globalThis.fetch, getClientId = () => '', getClientSecret = () => '', vault = null, metrics = null } = {}) {
  const clearVaultCredential = async (record) => {
    if (record.tokenStorageMode !== 'SERVER_VAULT') return true;
    if (!vault || typeof vault.clear !== 'function') return false;
    try {
      await vault.clear(record);
      return true;
    } catch (_) {
      return false;
    }
  };

  const refresh = async ({ provider, record, context = {} }) => {
    if (provider.tokenPolicy && provider.tokenPolicy.refresh === 'NONE') return { ok: false, code: 'refresh_unsupported' };
    let storedCredential;
    if (record.tokenStorageMode === 'SERVER_VAULT') {
      try { storedCredential = await vault.get(record); }
      catch (_) { return { ok: false, code: 'vault_read_failed', retryable: true }; }
    }
    const credential = tokenString(record.tokenStorageMode === 'SERVER_VAULT' ? storedCredential : context.credential);
    if (!safeToken(credential)) { if (metrics && metrics.reauth) metrics.reauth({ provider: provider.providerId, reason: 'credential_required' }); return { ok: false, code: 'credential_required', reauthRequired: true }; }
    const result = await requestToken({ fetchImpl, provider, getClientId, getClientSecret, grantType: 'refresh_token',
      params: { refresh_token: credential }, timeoutMs: provider.health && provider.health.timeoutMs, metrics });
    if (!result.ok) {
      if (result.code === 'invalid_grant') {
        const cleared = await clearVaultCredential(record);
        if (metrics && metrics.reauth) metrics.reauth({ provider: provider.providerId, reason: result.code });
        return { ...result, reauthRequired: true, credentialCleanupCompleted: cleared, credentialCleanupRequired: !cleared,
          ...(cleared ? {} : { code: 'vault_clear_failed' }) };
      }
      if (result.ambiguous && provider.tokenPolicy && provider.tokenPolicy.refreshRotationPolicy === 'ROTATES') {
        const cleared = await clearVaultCredential(record);
        if (metrics && metrics.reauth) metrics.reauth({ provider: provider.providerId, reason: result.code });
        return { ...result, reauthRequired: true, credentialCleanupCompleted: cleared, credentialCleanupRequired: !cleared,
          code: cleared ? 'refresh_rotation_outcome_unknown' : 'vault_clear_failed' };
      }
      return result;
    }
    if (provider.tokenPolicy && provider.tokenPolicy.refreshRotationPolicy === 'ROTATES' && !provider.tokenPolicy.preserveRefreshTokenWhenOmitted && !result.refreshToken) {
      const cleared = await clearVaultCredential(record);
      return { ok: false, code: cleared ? 'refresh_rotation_token_missing' : 'vault_clear_failed',
        reauthRequired: true, credentialCleanupCompleted: cleared, credentialCleanupRequired: !cleared };
    }
    if (record.tokenStorageMode === 'SERVER_VAULT' && result.refreshToken && result.refreshToken !== credential) {
      try { await vault.put(record, result.refreshToken); if (metrics && metrics.vaultWrite) metrics.vaultWrite({ provider: provider.providerId, operation: 'refresh_rotation' }); }
      catch (_) {
        const cleared = await clearVaultCredential(record);
        return { ok: false, code: cleared ? 'refresh_rotation_persist_failed' : 'vault_clear_failed',
          reauthRequired: true, credentialCleanupCompleted: cleared, credentialCleanupRequired: !cleared };
      }
    }
    return { ok: true, refreshed: true, accessToken: result.accessToken, expiresIn: result.expiresIn,
      refreshToken: result.refreshToken };
  };

  const health = async ({ provider, record }) => {
    const refreshed = await refresh({ provider, record });
    if (!refreshed.ok || !safeToken(refreshed.accessToken)) {
      return { status: 'FAILED', revoked: refreshed.reauthRequired === true, safeCode: safeCode(refreshed.code) || 'credential_unavailable' };
    }
    const credential = refreshed.accessToken;
    const healthStartedAt = Date.now();
    let response;
    let headers = { Accept: 'application/json', Authorization: `Bearer ${credential}` };
    let healthBody;
    if (provider.health.kind === 'TOKEN_INTROSPECTION') {
      const auth = credentials(provider, getClientId, getClientSecret);
      if (!auth) return { status: 'FAILED', safeCode: 'client_misconfigured' };
      headers = { Accept: 'application/json', 'Content-Type': 'application/x-www-form-urlencoded',
        Authorization: `Basic ${Buffer.from(`${auth.clientId}:${auth.clientSecret}`).toString('base64')}` };
      healthBody = new URLSearchParams({ token: credential }).toString();
    } else if (provider.health.body) {
      headers['Content-Type'] = 'application/json';
      healthBody = provider.health.body;
    }
    try {
      response = await timeoutFetch(fetchImpl, provider.health.endpoint, {
        method: provider.health.method || 'GET', headers, body: healthBody,
      }, provider.health.timeoutMs);
    } catch (_) { if (metrics && metrics.healthFailure) metrics.healthFailure({ provider: provider.providerId, reason: 'transport' }); return { status: 'FAILED', safeCode: 'provider_unavailable' }; }
    if (metrics && metrics.latency) metrics.latency({ provider: provider.providerId, operation: 'health' }, Date.now() - healthStartedAt);
    if (provider.health.revokedStatuses.includes(response.status)) { if (metrics && metrics.reauth) metrics.reauth({ provider: provider.providerId, reason: 'health_revoked' }); return { status: 'FAILED', revoked: true, safeCode: 'reauth_required' }; }
    if (provider.health.insufficientScopeStatuses.includes(response.status)) return { status: 'DEGRADED', insufficientScope: true, safeCode: 'scope_insufficient' };
    if (response.status === 429 || response.status >= 500) return { status: 'FAILED', safeCode: 'provider_unavailable' };
    if (!provider.health.successStatuses.includes(response.status)) return { status: 'FAILED', safeCode: 'provider_request_rejected' };
    if (provider.health.kind === 'TOKEN_INTROSPECTION') {
      try {
        const body = await response.json();
        return body && body.active === true
          ? { status: 'HEALTHY', safeCode: 'probe_ok' }
          : { status: 'FAILED', revoked: true, safeCode: 'reauth_required' };
      } catch (_) { return { status: 'FAILED', safeCode: 'provider_request_rejected' }; }
    }
    if (provider.providerId === 'monday') {
      try {
        const body = await response.json();
        if (body && Array.isArray(body.errors) && body.errors.length) {
          const denied = body.errors.some((error) => {
            const code = error && error.extensions && error.extensions.code;
            const status = error && error.extensions && Number(error.extensions.status_code);
            return status === 403 || (typeof code === 'string' && /FORBIDDEN|PERMISSION|SCOPE/i.test(code));
          });
          return { status: 'DEGRADED', insufficientScope: denied, safeCode: denied ? 'scope_insufficient' : 'provider_request_rejected' };
        }
      } catch (_) { return { status: 'FAILED', safeCode: 'provider_request_rejected' }; }
    }
    return { status: 'HEALTHY', safeCode: 'probe_ok' };
  };

  const revoke = async ({ provider, record }) => {
    if (!provider.revoke || !provider.revoke.supported || !provider.revocationEndpoint) return { ok: false, skipped: true };
    // The vault stores refresh tokens only. Never send a refresh token to an endpoint
    // whose documented contract only accepts access tokens (Box).
    if (provider.revoke.accepts === 'ACCESS_TOKEN') return { ok: false, skipped: false };
    const credential = record.tokenStorageMode === 'SERVER_VAULT' && vault ? tokenString(await vault.get(record)) : null;
    if (!safeToken(credential)) return { ok: false };
    const auth = credentials(provider, getClientId, getClientSecret);
    if (!auth) return { ok: false };
    const body = { token: credential };
    const headers = { Accept: 'application/json' };
    const revokeAuth = provider.revokeClientAuthentication || provider.clientAuthentication;
    if (revokeAuth && revokeAuth.kind === 'BASIC') headers.Authorization = `Basic ${Buffer.from(`${auth.clientId}:${auth.clientSecret}`).toString('base64')}`;
    else { body.client_id = auth.clientId; body.client_secret = auth.clientSecret; }
    let payload;
    if (provider.revokeRequestFormat === 'json') {
      headers['Content-Type'] = 'application/json';
      payload = JSON.stringify(body);
    } else {
      headers['Content-Type'] = 'application/x-www-form-urlencoded';
      payload = new URLSearchParams(body).toString();
    }
    try {
      const response = await timeoutFetch(fetchImpl, provider.revocationEndpoint, { method: 'POST', headers, body: payload }, 15000);
      return { ok: response.ok };
    } catch (_) { return { ok: false }; }
  };

  const accessToken = async ({ provider, record, context = {} }) => {
    const result = await refresh({ provider, record, context });
    if (!result.ok) throw new Error(result.code || 'provider_unavailable');
    if (!safeToken(context.devicePublicKey) || !safeToken(context.operationId)) throw new Error('device_binding_required');
    const fingerprint = crypto.createHash('sha256').update(String(context.credential || record.keyHash)).digest('hex');
    const info = sealInfo({ kind: 'accessToken', uid: record.subjectUid, serverProjectId: record.serverProjectId, provider: record.providerId, connectionId: record.connectionId, operationId: context.operationId, fingerprint });
    const payload = { access_token: result.accessToken, expires_in: result.expiresIn };
    // DEVICE_HPKE has no server-side durable refresh credential. When the
    // provider rotates it, the replacement must cross the boundary only in
    // the authenticated HPKE result so the device can durably replace its
    // local credential. SERVER_VAULT never receives a refresh token.
    if (record.tokenStorageMode === 'DEVICE_HPKE' && safeToken(result.refreshToken)) payload.refresh_token = result.refreshToken;
    const sealed = hpke.seal(Buffer.from(context.devicePublicKey, 'base64url'), info, Buffer.from(JSON.stringify(payload), 'utf8')).toString('base64url');
    return { sealed, suite: hpke.SUITE, operationId: context.operationId };
  };

  const exchange = async ({ provider, callback }) => {
    const verifier = callback.codeVerifier;
    const pkceRequired = provider.pkce === 'REQUIRED_S256' || pkceRequiredForRedirect(provider, callback.redirectUri);
    if (pkceRequired && (typeof verifier !== 'string' || !PKCE_VERIFIER.test(verifier))) throw new Error('invalid_code_verifier');
    if (verifier !== undefined && (!['REQUIRED_S256', 'OPTIONAL_S256'].includes(provider.pkce) ||
        typeof verifier !== 'string' || !PKCE_VERIFIER.test(verifier))) throw new Error('invalid_code_verifier');
    const result = await requestToken({ fetchImpl, provider, getClientId, getClientSecret, grantType: 'authorization_code',
      params: { code: callback.authorizationCode || callback.code, redirect_uri: callback.redirectUri || '', ...(verifier ? { code_verifier: verifier } : {}) }, timeoutMs: provider.health && provider.health.timeoutMs, metrics });
    if (!result.ok) throw new Error(safeCode(result.code) || 'provider_exchange_failed');
    if (!result.refreshToken) throw new Error('token_response_malformed');
    return { credential: result.refreshToken, providerSubject: callback.providerSubject };
  };
  return { exchange, refresh, health, revoke, accessToken };
}

module.exports = { createConnectionExecution };
