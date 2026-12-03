'use strict';

const crypto = require('node:crypto');
const hpke = require('./hpke');
const { sealInfo } = require('./canonical');

const API = 'https://api.github.com';
const API_VERSION = '2022-11-28';
const MAX_REPOSITORIES = 500;
const MAX_TOKEN_LIFETIME_MS = 60 * 60 * 1000;
const STATE_TTL_MS = 10 * 60 * 1000;
const APP_JWT_TTL_SECONDS = 9 * 60;
const REPOSITORY = /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/;
const INSTALLATION_ID = /^[1-9][0-9]{0,19}$/;
const SAFE_ID = /^[A-Za-z0-9_-]{1,128}$/;

const GITHUB_APP_CONTRACT = Object.freeze({
  contractVersion: 1,
  providerId: 'github_app',
  authMode: 'PROVIDER_SPECIFIC',
  privateKeyStorage: 'SERVER_SECRET_MANAGER_ONLY',
  installationTokenLifetime: 'GITHUB_DEFINED_MAX_ONE_HOUR',
  repositorySelection: 'EXPLICIT_ALLOW_LIST_ONLY',
  webhookEvents: Object.freeze(['installation', 'installation_repositories']),
  permissions: Object.freeze({ contents: 'read', metadata: 'read' }),
  officialDocs: Object.freeze([
    'https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/about-authentication-with-a-github-app',
    'https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-an-installation-access-token-for-a-github-app',
    'https://docs.github.com/en/webhooks/webhook-events-and-payloads',
    'https://docs.github.com/en/rest/apps/installations',
  ]),
});

class GithubAppError extends Error {
  constructor(code, message, details = {}) {
    super(message);
    this.name = 'GithubAppError';
    this.code = code;
    this.details = details;
  }
}

function requireString(value, name, max = 128) {
  if (typeof value !== 'string' || value.length === 0 || value.length > max) {
    throw new GithubAppError('invalid_argument', `${name} is invalid`, { field: name });
  }
  return value;
}

function normalizeInstallationId(value) {
  const text = String(value);
  if (!INSTALLATION_ID.test(text)) throw new GithubAppError('invalid_installation', 'Installation id is invalid');
  return Number(text);
}

function normalizeRepository(value) {
  if (typeof value !== 'string' || value.length > 256 || !REPOSITORY.test(value) || /[\s]/.test(value)) {
    throw new GithubAppError('invalid_repository', 'Repository must use the owner/name form');
  }
  return value;
}

function normalizeRepositories(values, { required = true } = {}) {
  if (!Array.isArray(values)) throw new GithubAppError('invalid_repository_selection', 'Repository allow-list is required');
  const normalized = [...new Set(values.map(normalizeRepository))];
  if (normalized.length > MAX_REPOSITORIES || (required && normalized.length === 0)) {
    throw new GithubAppError('invalid_repository_selection', 'An explicit repository allow-list is required');
  }
  return normalized.sort();
}

function normalizePermissions(value = {}) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new GithubAppError('invalid_permissions', 'Permissions are invalid');
  const allowed = { contents: 'read', metadata: 'read' };
  for (const [key, requested] of Object.entries(value)) {
    if (!Object.prototype.hasOwnProperty.call(allowed, key) || requested !== allowed[key]) {
      throw new GithubAppError('invalid_permissions', 'Requested permissions exceed the GitHub App contract');
    }
  }
  return Object.freeze({ ...allowed });
}

function selection(input = {}) {
  const installationId = normalizeInstallationId(input.installationId);
  const repositories = normalizeRepositories(input.repositories);
  return Object.freeze({ installationId, repositories, permissions: normalizePermissions(input.permissions) });
}

function base64url(value) {
  return Buffer.from(value).toString('base64url');
}

function createAppJwt({ appId, privateKey, nowMs = Date.now() } = {}) {
  if (!/^[1-9][0-9]{0,19}$/.test(String(appId))) throw new GithubAppError('app_misconfigured', 'GitHub App id is missing or invalid');
  if (typeof privateKey !== 'string' || privateKey.length < 64 || !privateKey.includes('PRIVATE KEY')) {
    throw new GithubAppError('app_misconfigured', 'GitHub App private key is unavailable');
  }
  const now = Math.floor(nowMs / 1000);
  const header = base64url(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
  const payload = base64url(JSON.stringify({ iat: now - 60, exp: now + APP_JWT_TTL_SECONDS, iss: String(appId) }));
  const unsigned = `${header}.${payload}`;
  let signature;
  try { signature = crypto.sign('RSA-SHA256', Buffer.from(unsigned), privateKey).toString('base64url'); }
  catch (_) { throw new GithubAppError('app_misconfigured', 'GitHub App private key is invalid'); }
  return `${unsigned}.${signature}`;
}

function safeErrorForStatus(status) {
  if (status === 401 || status === 404) return 'installation_unavailable';
  if (status === 403) return 'github_permission_denied';
  if (status === 429 || status >= 500) return 'github_unavailable';
  return 'github_request_rejected';
}

function normalizeApiResponse(body) {
  if (!body || typeof body !== 'object' || Array.isArray(body)) throw new GithubAppError('github_response_malformed', 'GitHub response is malformed');
  return body;
}

function repositoryNamesFromResponse(body) {
  return new Set((Array.isArray(body.repositories) ? body.repositories : []).map((repo) => repo && typeof repo.full_name === 'string' ? repo.full_name : '').filter(Boolean));
}

function validateInstallationResponse(body, requested) {
  const account = body && body.account;
  if (!account || !Number.isInteger(account.id) || typeof account.login !== 'string') throw new GithubAppError('github_response_malformed', 'GitHub installation account is missing');
  const repos = Array.isArray(body.repositories) ? body.repositories : [];
  const available = new Set(repos.map((repo) => repo && typeof repo.full_name === 'string' ? repo.full_name : '').filter(Boolean));
  for (const repo of requested) if (!available.has(repo)) throw new GithubAppError('repository_not_installed', 'A requested repository is not available to this installation');
  return Object.freeze({ accountId: account.id, accountLogin: account.login, repositorySelection: body.repository_selection || 'selected' });
}

class GithubAppClient {
  constructor({ appId, privateKey, fetchImpl = globalThis.fetch, now = () => Date.now(), apiBase = API } = {}) {
    this.appId = appId;
    this.privateKey = privateKey;
    this.fetch = fetchImpl;
    this.now = now;
    this.apiBase = apiBase.replace(/\/$/, '');
    if (typeof this.fetch !== 'function') throw new TypeError('GithubAppClient requires fetch');
  }

  async _request(path, { method = 'GET', token, body, appJwt = false } = {}) {
    const headers = {
      Accept: 'application/vnd.github+json',
      'X-GitHub-Api-Version': API_VERSION,
    };
    if (appJwt) headers.Authorization = `Bearer ${createAppJwt({ appId: this.appId, privateKey: this.privateKey, nowMs: this.now() })}`;
    else if (token) headers.Authorization = `Bearer ${token}`;
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    let response;
    try {
      response = await this.fetch(`${this.apiBase}${path}`, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), redirect: 'error' });
    } catch (_) { throw new GithubAppError('github_unavailable', 'GitHub is unavailable'); }
    let payload = null;
    try { payload = response.status === 204 || response.status === 202 ? null : normalizeApiResponse(await response.json()); } catch (_) {
      if (!response.ok) throw new GithubAppError(safeErrorForStatus(response.status), 'GitHub rejected the request');
      throw new GithubAppError('github_response_malformed', 'GitHub response is malformed');
    }
    if (!response.ok) throw new GithubAppError(safeErrorForStatus(response.status), 'GitHub rejected the request', { status: response.status });
    return payload;
  }

  async getInstallation(installationId) {
    const id = normalizeInstallationId(installationId);
    return this._request(`/app/installations/${id}`, { appJwt: true });
  }

  async createInstallationToken(input) {
    const chosen = selection(input);
    const installation = await this.getInstallation(chosen.installationId);
    const installationInfo = validateInstallationResponse(installation, chosen.repositories);
    const body = { repositories: chosen.repositories, permissions: chosen.permissions };
    const result = await this._request(`/app/installations/${chosen.installationId}/access_tokens`, { method: 'POST', appJwt: true, body });
    if (typeof result.token !== 'string' || result.token.length < 16 || typeof result.expires_at !== 'string') {
      throw new GithubAppError('github_response_malformed', 'GitHub installation token response is malformed');
    }
    const expiresMs = Date.parse(result.expires_at);
    if (!Number.isFinite(expiresMs) || expiresMs <= this.now() || expiresMs > this.now() + MAX_TOKEN_LIFETIME_MS + 5 * 60 * 1000) {
      throw new GithubAppError('github_response_malformed', 'GitHub installation token expiry is invalid');
    }
    const returned = repositoryNamesFromResponse(result);
    if (returned.size && [...returned].some((repo) => !chosen.repositories.includes(repo))) {
      throw new GithubAppError('repository_allow_list_violation', 'GitHub returned a repository outside the requested allow-list');
    }
    return Object.freeze({ token: result.token, expiresAt: result.expires_at, expiresAtMs: expiresMs, installation: installationInfo, repositories: chosen.repositories, permissions: chosen.permissions });
  }

  async revokeInstallationToken(token) {
    requireString(token, 'token', 65536);
    await this._request('/installation/token', { method: 'DELETE', token });
    return Object.freeze({ ok: true });
  }

  async removeInstallation(installationId) {
    const id = normalizeInstallationId(installationId);
    await this._request(`/app/installations/${id}`, { method: 'DELETE', appJwt: true });
    return Object.freeze({ ok: true, installationId: id });
  }

  async health(token) {
    requireString(token, 'token', 65536);
    const result = await this._request('/installation/repositories', { token });
    if (!result || !Array.isArray(result.repositories)) throw new GithubAppError('github_response_malformed', 'GitHub installation health response is malformed');
    return Object.freeze({ ok: true, repositoryCount: result.repositories.length });
  }
}

function verifyWebhookSignature(rawBody, signature, secret) {
  if (!Buffer.isBuffer(rawBody) && typeof rawBody !== 'string') return false;
  if (typeof signature !== 'string' || !/^sha256=[a-f0-9]{64}$/i.test(signature) || typeof secret !== 'string' || secret.length < 16) return false;
  const expected = `sha256=${crypto.createHmac('sha256', secret).update(rawBody).digest('hex')}`;
  const a = Buffer.from(expected, 'utf8');
  const b = Buffer.from(signature, 'utf8');
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

function webhookAction(eventName, payload) {
  if (eventName === 'installation' && ['deleted', 'suspend'].includes(payload && payload.action)) return payload.action;
  if (eventName === 'installation_repositories' && ['added', 'removed'].includes(payload && payload.action)) return payload.action;
  return null;
}

function sealInstallationToken({ token, expiresAtMs, subjectUid, serverProjectId, connectionId, repository, operationId, devicePublicKey }) {
  requireString(token, 'token', 65536);
  requireString(subjectUid, 'subjectUid');
  requireString(serverProjectId, 'serverProjectId');
  requireString(connectionId, 'connectionId');
  requireString(repository, 'repository', 256);
  requireString(operationId, 'operationId');
  if (typeof devicePublicKey !== 'string' || devicePublicKey.length < 32) throw new GithubAppError('device_binding_required', 'Device binding is required');
  const info = sealInfo({ kind: 'githubAppInstallationToken', uid: subjectUid, serverProjectId, provider: 'github_app', connectionId, operationId, fingerprint: crypto.createHash('sha256').update(repository).digest('hex') });
  const sealed = hpke.seal(Buffer.from(devicePublicKey, 'base64url'), info, Buffer.from(JSON.stringify({ access_token: token, expires_at: new Date(expiresAtMs).toISOString(), repository }), 'utf8')).toString('base64url');
  return Object.freeze({ type: 'AIRI_GITHUB_APP_ACCESS_TOKEN', sealed, suite: hpke.SUITE, operationId, expiresAt: new Date(expiresAtMs).toISOString(), repository });
}

module.exports = {
  API_VERSION,
  APP_JWT_TTL_SECONDS,
  GITHUB_APP_CONTRACT,
  MAX_REPOSITORIES,
  STATE_TTL_MS,
  GithubAppClient,
  GithubAppError,
  createAppJwt,
  normalizeInstallationId,
  normalizeRepository,
  normalizeRepositories,
  normalizePermissions,
  selection,
  validateInstallationResponse,
  verifyWebhookSignature,
  webhookAction,
  sealInstallationToken,
};
