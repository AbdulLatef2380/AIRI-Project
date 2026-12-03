'use strict';
/**
 * Generic OAuth Broker core (plan §2/§0). Stateless with respect to CREDENTIALS: it keeps no
 * access or refresh token anywhere. It keeps only temporary operation state (idempotency, a
 * sealed result for <= 15 minutes, refresh leases, rate counters). Everything is dependency
 * injected so it runs under node:test with a fake provider and an in-memory store.
 *
 * Callers (index.js) must already have verified BOTH an App Check token (app/device
 * authenticity) and a Firebase Auth ID token (user identity); `ctx.uid` is that user.
 */
const crypto = require('node:crypto');
const hpke = require('./hpke');
const { sealInfo } = require('./canonical');
const { RESULT_FIELDS } = require('./providers');
const { isProviderReleaseEnabled } = require('./release-policy');

const UUID_V4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const CONNECTION_ID = /^[A-Za-z0-9_.-]{1,64}$/;
const PROJECT_ID = /^[A-Za-z0-9_.:-]{1,128}$/;
const B64URL = /^[A-Za-z0-9_-]+$/;
const PKCE_VERIFIER = /^[A-Za-z0-9\-._~]{43,128}$/;
const PROVIDER_TIMEOUT_MS = 15_000;
const MAX_PROVIDER_BODY = 64 * 1024;
const MAX_SECRET_FIELD = 4096;

const DEFAULT_LIMITS = Object.freeze({
  exchange: { limit: 10, windowMs: 60_000 },
  refresh: { limit: 20, windowMs: 60_000 },
  revoke: { limit: 10, windowMs: 60_000 },
});

const sha256Hex = (s) => crypto.createHash('sha256').update(s, 'utf8').digest('hex');
const b64urlDecode = (s) => Buffer.from(s, 'base64url');
const fail = (code, retryable = false) => ({ ok: false, code, retryable });

function pkceRequiredForRedirect(spec, redirectUri) {
  const kinds = spec.pkceRequiredRedirectKinds || [];
  if (typeof redirectUri !== 'string') return false;
  let url;
  try { url = new URL(redirectUri); } catch (_) { return false; }
  if (kinds.includes('LOOPBACK') && ['localhost', '127.0.0.1', '::1'].includes(url.hostname)) return true;
  return kinds.includes('CUSTOM_SCHEME') && !['http:', 'https:'].includes(url.protocol);
}

/** Closed vocabulary: no free text, no request or response fragments can reach the log. */
const LOG_FIELDS = ['event', 'provider', 'kind', 'code', 'status'];
function safeLogger(sink) {
  return (entry) => {
    const clean = {};
    for (const f of LOG_FIELDS) {
      const v = entry[f];
      if (typeof v === 'number' || (typeof v === 'string' && /^[a-z0-9_.-]{1,40}$/.test(v))) clean[f] = v;
    }
    try { sink(clean); } catch (_) { /* logging must never break a request */ }
  };
}

function createBroker({
  providers, enabledProviders, getClientId, getSecret, allowedRedirects, store,
  fetchImpl = globalThis.fetch, now = Date.now, log = () => {}, limits = DEFAULT_LIMITS,
}) {
  const emit = safeLogger(log);
  const enabled = new Set(enabledProviders);

  function resolveProvider(id) {
    if (typeof id !== 'string' || !enabled.has(id) || !Object.hasOwn(providers, id)) return null;
    const spec = providers[id];
    return spec.tokenUrl && isProviderReleaseEnabled(spec) ? { id, ...spec } : null;
  }

  function validateDevice(req) {
    const projectId = req.serverProjectId ?? req.projectId;
    if (typeof projectId !== 'string' || !PROJECT_ID.test(projectId)) return 'invalid_project_id';
    if (typeof req.operationId !== 'string' || !UUID_V4.test(req.operationId)) return 'invalid_operation_id';
    if (typeof req.connectionId !== 'string' || !CONNECTION_ID.test(req.connectionId)) return 'invalid_connection_id';
    if (typeof req.devicePublicKey !== 'string' || !B64URL.test(req.devicePublicKey) ||
        b64urlDecode(req.devicePublicKey).length !== hpke.N_ENC) return 'invalid_device_key';
    return null;
  }
  function tenantProjectId(req) { return req.serverProjectId ?? req.projectId; }
  const secretField = (v) => typeof v === 'string' && v.length > 0 && v.length <= MAX_SECRET_FIELD;

  async function callProvider(spec, url, params) {
    const clientId = getClientId(spec.id);
    const clientSecret = getSecret(spec.id);
    if (!clientId || !clientSecret) return fail('provider_not_configured');
    const headers = { Accept: 'application/json' };
    const body = { ...params };
    if ((spec.tokenClientAuth || spec.clientAuth) === 'basic') {
      headers.Authorization = 'Basic ' + Buffer.from(`${clientId}:${clientSecret}`).toString('base64');
    } else {
      body.client_id = clientId;
      body.client_secret = clientSecret;
    }
    let payload;
    if ((spec.tokenRequestFormat || spec.requestFormat) === 'json') {
      headers['Content-Type'] = 'application/json';
      payload = JSON.stringify(body);
    } else {
      headers['Content-Type'] = 'application/x-www-form-urlencoded';
      payload = new URLSearchParams(body).toString();
    }
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), PROVIDER_TIMEOUT_MS);
    let status; let text;
    const rotatingRefresh = params.grant_type === 'refresh_token' &&
      (spec.refreshRotationPolicy === 'ROTATES' || spec.rotatesRefreshToken === true);
    try {
      const res = await fetchImpl(url, { method: 'POST', headers, body: payload, signal: controller.signal, redirect: 'error' });
      status = res.status;
      text = await res.text();
    } catch (_) {
      return rotatingRefresh ? fail('refresh_rotation_outcome_unknown') : fail('provider_unavailable', true);
    } finally {
      clearTimeout(timer);
    }
    // A definitive 429/5xx response is retryable; only a lost or malformed response
    // leaves rotation outcome ambiguous. Never log or persist response text.
    if (status === 429 || status >= 500) return fail('provider_unavailable', true);
    if (text.length > MAX_PROVIDER_BODY) return rotatingRefresh ? fail('refresh_rotation_response_unknown') : fail('token_response_malformed');
    let json;
    try { json = JSON.parse(text); } catch (_) { json = null; }
    if (!json && rotatingRefresh) return fail('refresh_rotation_response_unknown');
    const err = json && typeof json.error === 'string' ? json.error : '';
    if (err === 'invalid_client' || err === 'unauthorized_client') return fail('provider_rejected_client');
    if (err || status < 200 || status >= 300) {
      return fail(err === 'invalid_grant' || err === 'bad_refresh_token' || status === 400 || status === 401
        ? 'grant_rejected' : 'token_exchange_rejected');
    }
    if (!json || typeof json.access_token !== 'string' || !json.access_token) return rotatingRefresh ? fail('refresh_rotation_response_unknown') : fail('token_response_malformed');
    if (params.grant_type === 'refresh_token' && spec.preserveRefreshTokenWhenOmitted === true &&
        (typeof json.refresh_token !== 'string' || !json.refresh_token)) {
      json.refresh_token = params.refresh_token;
    }
    if (rotatingRefresh && (typeof json.refresh_token !== 'string' || !json.refresh_token)) return fail('refresh_rotation_token_missing');
    return { ok: true, json };
  }

  function normalize(json) {
    const out = { v: 1, issued_at: now() };
    for (const f of RESULT_FIELDS) {
      if (json[f] === undefined || json[f] === null) continue;
      if (f === 'scope' && Array.isArray(json[f])) out[f] = json[f].filter((x) => typeof x === 'string').join(' ');
      else if (typeof json[f] === 'string' || typeof json[f] === 'number') out[f] = json[f];
    }
    return out;
  }

  /** Shared exchange/refresh pipeline: begin -> (provider) -> seal -> complete. */
  async function run(ctx, req, spec, kind, secretValue, providerUrl, providerParams) {
    const serverProjectId = tenantProjectId(req);
    const lim = limits[kind];
    if (!(await store.allow({ uid: ctx.uid, serverProjectId, projectId: serverProjectId, provider: spec.id, bucket: kind, limit: lim.limit, windowMs: lim.windowMs }))) {
      emit({ event: 'rate_limited', provider: spec.id, kind });
      return fail('rate_limited', true);
    }
    const fingerprint = sha256Hex(secretValue);
    const info = sealInfo({
      kind, uid: ctx.uid, serverProjectId, projectId: serverProjectId, provider: spec.id, connectionId: req.connectionId, operationId: req.operationId, fingerprint,
    });
    const key = { id: req.operationId, uid: ctx.uid, serverProjectId, projectId: serverProjectId, provider: spec.id, connectionId: req.connectionId, useLease: kind === 'refresh' };
    const begun = await store.begin({ ...key, kind, fingerprint });
    switch (begun.state) {
      case 'replay': return { ok: true, operationId: req.operationId, replay: true, sealed: begun.sealed, suite: hpke.SUITE };
      case 'failed_replay': return fail(begun.code, false);
      case 'in_progress': return fail('in_progress', true);
      case 'lease_held': return fail('lease_held', true);
      case 'conflict': return fail('operation_conflict');
      default: break;
    }
    const out = await callProvider(spec, providerUrl, providerParams);
    if (!out.ok) {
      if (out.retryable) await store.release(key); else await store.fail({ ...key, code: out.code });
      emit({ event: 'provider_failure', provider: spec.id, kind, code: out.code });
      return out;
    }
    let sealed;
    try {
      sealed = hpke.seal(b64urlDecode(req.devicePublicKey), info, Buffer.from(JSON.stringify(normalize(out.json)), 'utf8')).toString('base64url');
    } catch (_) {
      // Tokens were obtained but cannot be delivered: nothing is persisted or logged.
      await store.fail({ ...key, code: 'seal_failed' });
      emit({ event: 'seal_failed', provider: spec.id, kind });
      return fail('seal_failed');
    }
    let stored = false;
    try { stored = await store.complete({ ...key, sealed }); } catch (_) { stored = false; }
    if (!stored) emit({ event: 'complete_not_stored', provider: spec.id, kind });
    // The sealed result is returned even if the idempotency write failed: the device can still open it.
    emit({ event: 'operation_done', provider: spec.id, kind });
    return { ok: true, operationId: req.operationId, replay: false, sealed, suite: hpke.SUITE };
  }

  return {
    async exchange(ctx, req = {}) {
      const spec = resolveProvider(req.provider);
      if (!spec) return fail('provider_not_enabled');
      const bad = validateDevice(req);
      if (bad) return fail(bad);
      if (!secretField(req.code)) return fail('invalid_code');
      if (typeof req.redirectUri !== 'string' || !allowedRedirects(spec.id).includes(req.redirectUri)) return fail('redirect_not_allowed');
      const params = { grant_type: 'authorization_code', code: req.code, redirect_uri: req.redirectUri };
      const pkceRequired = spec.pkcePolicy === 'REQUIRED_S256' || pkceRequiredForRedirect(spec, req.redirectUri);
      const pkceAllowed = ['REQUIRED_S256', 'OPTIONAL_S256'].includes(spec.pkcePolicy) || spec.pkce === true;
      if (pkceRequired && req.codeVerifier === undefined) return fail('invalid_code_verifier');
      if (req.codeVerifier !== undefined) {
        if (!pkceAllowed || typeof req.codeVerifier !== 'string' || !PKCE_VERIFIER.test(req.codeVerifier)) return fail('invalid_code_verifier');
        params.code_verifier = req.codeVerifier;
      }
      return run(ctx, req, spec, 'exchange', req.code, spec.tokenUrl, params);
    },

    async refresh(ctx, req = {}) {
      const spec = resolveProvider(req.provider);
      if (!spec) return fail('provider_not_enabled');
      if (spec.noRefresh) return fail('refresh_unsupported');
      const bad = validateDevice(req);
      if (bad) return fail(bad);
      if (!secretField(req.refreshToken)) return fail('invalid_refresh_token');
      return run(ctx, req, spec, 'refresh', req.refreshToken, spec.refreshUrl || spec.tokenUrl,
        { grant_type: 'refresh_token', refresh_token: req.refreshToken });
    },

    async revoke(ctx, req = {}) {
      const serverProjectId = tenantProjectId(req);
      if (typeof serverProjectId !== 'string' || !PROJECT_ID.test(serverProjectId)) return fail('invalid_project_id');
      const spec = resolveProvider(req.provider);
      if (!spec) return fail('provider_not_enabled');
      if (!secretField(req.token)) return fail('invalid_token');
      if (!(await store.allow({ uid: ctx.uid, serverProjectId, projectId: serverProjectId, provider: spec.id, bucket: 'revoke', limit: limits.revoke.limit, windowMs: limits.revoke.windowMs }))) {
        return fail('rate_limited', true);
      }
      if (!spec.revokeUrl) return { ok: true, revoked: false, reason: 'unsupported' };
      if (spec.revokeAccepts === 'ACCESS_TOKEN' && req.tokenTypeHint !== 'access_token') return fail('invalid_token_type');
      if (spec.revokeAccepts === 'REFRESH_TOKEN' && req.tokenTypeHint !== 'refresh_token') return fail('invalid_token_type');
      const params = { token: req.token };
      if (req.tokenTypeHint === 'refresh_token' || req.tokenTypeHint === 'access_token') params.token_type_hint = req.tokenTypeHint;
      // A revoke endpoint answers with an empty body on success: reuse the provider call but accept that.
      const clientId = getClientId(spec.id); const clientSecret = getSecret(spec.id);
      if (!clientId || !clientSecret) return fail('provider_not_configured');
      const headers = { 'Content-Type': 'application/x-www-form-urlencoded', Accept: 'application/json' };
      const body = { ...params };
      if ((spec.revokeClientAuth || spec.clientAuth) === 'basic') headers.Authorization = 'Basic ' + Buffer.from(`${clientId}:${clientSecret}`).toString('base64');
      else { body.client_id = clientId; body.client_secret = clientSecret; }
      const revokeFormat = spec.revokeRequestFormat || 'form';
      const revokePayload = revokeFormat === 'json' ? JSON.stringify(body) : new URLSearchParams(body).toString();
      headers['Content-Type'] = revokeFormat === 'json' ? 'application/json' : 'application/x-www-form-urlencoded';
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), PROVIDER_TIMEOUT_MS);
      try {
        const res = await fetchImpl(spec.revokeUrl, { method: 'POST', headers, body: revokePayload, signal: controller.signal, redirect: 'error' });
        emit({ event: 'revoke', provider: spec.id, status: res.status });
        if (res.status >= 200 && res.status < 300) return { ok: true, revoked: true };
        return fail(res.status === 429 || res.status >= 500 ? 'provider_unavailable' : 'revoke_rejected', res.status === 429 || res.status >= 500);
      } catch (_) {
        return fail('provider_unavailable', true);
      } finally {
        clearTimeout(timer);
      }
    },

    async ack(ctx, req = {}) {
      const serverProjectId = tenantProjectId(req);
      if (typeof serverProjectId !== 'string' || !PROJECT_ID.test(serverProjectId)) return fail('invalid_project_id');
      if (typeof req.operationId !== 'string' || !UUID_V4.test(req.operationId)) return fail('invalid_operation_id');
      return (await store.ack({ id: req.operationId, uid: ctx.uid, serverProjectId, projectId: serverProjectId, provider: req.provider, connectionId: req.connectionId })) === 'ok' ? { ok: true } : fail('operation_conflict');
    },
  };
}

module.exports = { createBroker, DEFAULT_LIMITS, safeLogger };
