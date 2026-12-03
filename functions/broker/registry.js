'use strict';

/**
 * Declarative Provider Adapter Registry.
 *
 * This module is intentionally side-effect free: it does not perform HTTP, read secrets,
 * or store credentials. It validates provider contracts before they can be selected by a
 * broker or a runtime adapter. Provider-specific behavior belongs in an adapter implementation.
 */

const AUTH_MODES = Object.freeze([
  'DIRECT_PKCE',
  'CONFIDENTIAL_BROKER',
  'PROVIDER_SPECIFIC',
  'API_KEY',
  'WEBHOOK',
  'MCP',
  'LOCAL',
]);

const CLIENT_AUTH_KINDS = Object.freeze([
  'NONE',
  'BODY',
  'BASIC',
  'PRIVATE_KEY_JWT',
  'PROVIDER_SPECIFIC',
]);

const PKCE_POLICIES = Object.freeze([
  'REQUIRED_S256',
  'OPTIONAL_S256',
  'UNSUPPORTED',
  'UNVERIFIED',
]);

const EVIDENCE_STATUSES = Object.freeze([
  'UNVERIFIED',
  'DOCS_VERIFIED',
  'DEVICE_VERIFIED',
  'ENABLED',
  'BLOCKED',
]);

const PERMISSIONS = Object.freeze(['READ', 'WRITE', 'DELETE', 'ADMIN']);
const AUTHENTICATED_HEALTH_KINDS = Object.freeze(['AUTHENTICATED_PROBE', 'PROVIDER_STATUS_ONLY', 'TOKEN_INTROSPECTION', 'COMPOSITE']);
const HTTP_METHODS = Object.freeze(['GET', 'POST']);
const REDIRECT_KINDS = Object.freeze(['CUSTOM_SCHEME', 'HTTPS_APP_LINK', 'LOOPBACK', 'PROVIDER_CALLBACK']);
const STORAGE_MODES = Object.freeze(['DEVICE_HPKE', 'SERVER_VAULT']);
const REVOKE_ACCEPTS = Object.freeze(['ACCESS_TOKEN', 'REFRESH_TOKEN', 'EITHER', 'NONE', 'UNKNOWN']);
const CONTRACT_VERSION = 1;

const hasOwn = (value, key) => Object.prototype.hasOwnProperty.call(value, key);
const isObject = (value) => value !== null && typeof value === 'object' && !Array.isArray(value);
const isNonEmptyString = (value) => typeof value === 'string' && value.trim().length > 0;
const isNonNegativeInteger = (value) => Number.isInteger(value) && value >= 0;
const isPositiveInteger = (value) => Number.isInteger(value) && value > 0;
const isArrayOfStrings = (value) => Array.isArray(value) && value.every(isNonEmptyString);
const isHttpsUrl = (value) => {
  if (!isNonEmptyString(value)) return false;
  try { return new URL(value).protocol === 'https:'; } catch (_) { return false; }
};

function validateEndpoint(path, value, errors, evidenceStatus) {
  if (typeof value === 'string' && value.startsWith('legacy-unverified:') && evidenceStatus === 'UNVERIFIED') return;
  if (!isHttpsUrl(value)) errors.push(issue(path, 'invalid_url', `${path} must be an HTTPS URL`));
}

function issue(path, code, message) {
  return { path, code, message };
}

function uniqueStrings(values) {
  return [...new Set(values)];
}

function freezeDeep(value) {
  if (!isObject(value) && !Array.isArray(value)) return value;
  for (const child of Object.values(value)) freezeDeep(child);
  return Object.freeze(value);
}

function clone(value) {
  return JSON.parse(JSON.stringify(value));
}

function validateScopeCatalog(scopeCatalog, errors) {
  if (!Array.isArray(scopeCatalog)) {
    errors.push(issue('scopeCatalog', 'invalid_type', 'scopeCatalog must be an array'));
    return;
  }
  const seen = new Set();
  scopeCatalog.forEach((scope, index) => {
    const path = `scopeCatalog[${index}]`;
    if (!isObject(scope)) {
      errors.push(issue(path, 'invalid_type', 'scope definition must be an object'));
      return;
    }
    if (!isNonEmptyString(scope.id)) errors.push(issue(`${path}.id`, 'required', 'scope id is required'));
    if (!PERMISSIONS.includes(scope.permission)) {
      errors.push(issue(`${path}.permission`, 'invalid_value', `permission must be one of ${PERMISSIONS.join(', ')}`));
    }
    if (!isNonEmptyString(scope.description)) errors.push(issue(`${path}.description`, 'required', 'scope description is required'));
    if (!isArrayOfStrings(scope.implies || [])) errors.push(issue(`${path}.implies`, 'invalid_type', 'implies must be an array of strings'));
    if (isNonEmptyString(scope.id)) {
      if (seen.has(scope.id)) errors.push(issue(`${path}.id`, 'duplicate', `duplicate scope '${scope.id}'`));
      seen.add(scope.id);
    }
  });
  const known = new Set(scopeCatalog.filter(isObject).map((scope) => scope.id));
  scopeCatalog.filter(isObject).forEach((scope, index) => {
    for (const implied of scope.implies || []) {
      if (!known.has(implied)) errors.push(issue(`scopeCatalog[${index}].implies`, 'unknown_scope', `implied scope '${implied}' is not declared`));
    }
  });
}

function validateSpec(input) {
  const errors = [];
  if (!isObject(input)) return [issue('$', 'invalid_type', 'provider adapter spec must be an object')];

  if (!isNonEmptyString(input.providerId) || !/^[a-z][a-z0-9_.-]{1,63}$/.test(input.providerId)) {
    errors.push(issue('providerId', 'invalid_value', 'providerId must match [a-z][a-z0-9_.-]{1,63}'));
  }
  if (!isPositiveInteger(input.adapterVersion)) errors.push(issue('adapterVersion', 'invalid_value', 'adapterVersion must be a positive integer'));
  if (input.contractVersion !== CONTRACT_VERSION) errors.push(issue('contractVersion', 'unsupported', `contractVersion must be ${CONTRACT_VERSION}`));
  if (!isPositiveInteger(input.errorMapVersion)) errors.push(issue('errorMapVersion', 'invalid_value', 'errorMapVersion must be a positive integer'));
  if (!isNonEmptyString(input.providerName)) errors.push(issue('providerName', 'required', 'providerName is required'));
  if (!AUTH_MODES.includes(input.authMode)) errors.push(issue('authMode', 'invalid_value', `authMode must be one of ${AUTH_MODES.join(', ')}`));
  if (!CLIENT_AUTH_KINDS.includes(input.clientAuthentication && input.clientAuthentication.kind)) {
    errors.push(issue('clientAuthentication.kind', 'invalid_value', `client authentication must be one of ${CLIENT_AUTH_KINDS.join(', ')}`));
  }
  if (!PKCE_POLICIES.includes(input.pkce)) errors.push(issue('pkce', 'invalid_value', `pkce must be one of ${PKCE_POLICIES.join(', ')}`));
  if (!EVIDENCE_STATUSES.includes(input.evidenceStatus)) errors.push(issue('evidenceStatus', 'invalid_value', `evidenceStatus must be one of ${EVIDENCE_STATUSES.join(', ')}`));
  if (!Array.isArray(input.officialDocs) || input.officialDocs.length === 0 || !input.officialDocs.every(isNonEmptyString)) {
    errors.push(issue('officialDocs', 'required', 'at least one official documentation URL is required'));
  }
  if (!isObject(input.redirectPolicy) || !REDIRECT_KINDS.includes(input.redirectPolicy.kind)) {
    errors.push(issue('redirectPolicy', 'invalid_value', `redirectPolicy.kind must be one of ${REDIRECT_KINDS.join(', ')}`));
  } else {
    if (typeof input.redirectPolicy.exact !== 'boolean') errors.push(issue('redirectPolicy.exact', 'invalid_type', 'redirectPolicy.exact must be boolean'));
    if (!isArrayOfStrings(input.redirectPolicy.hosts || [])) errors.push(issue('redirectPolicy.hosts', 'invalid_type', 'redirectPolicy.hosts must be an array of strings'));
  }

  const oauthMode = ['DIRECT_PKCE', 'CONFIDENTIAL_BROKER', 'PROVIDER_SPECIFIC'].includes(input.authMode);
  const releaseEligible = input.enabledInRelease === true || ['DEVICE_VERIFIED', 'ENABLED'].includes(input.evidenceStatus);
  if (oauthMode && !isNonEmptyString(input.authorizationEndpoint)) errors.push(issue('authorizationEndpoint', 'required', 'OAuth adapter requires authorizationEndpoint'));
  // A reviewed but unresolved endpoint may remain visible as a blocked contract. It cannot be
  // enabled until all runtime endpoints are present and the credentialed/device gates pass.
  if (oauthMode && releaseEligible && !isNonEmptyString(input.tokenEndpoint)) errors.push(issue('tokenEndpoint', 'required', 'release-eligible OAuth adapter requires tokenEndpoint'));
  if (input.authMode === 'CONFIDENTIAL_BROKER' && input.clientAuthentication && input.clientAuthentication.kind === 'NONE') {
    errors.push(issue('clientAuthentication', 'invalid_combination', 'confidential broker cannot use NONE client authentication'));
  }
  if (input.authMode === 'DIRECT_PKCE' && !['REQUIRED_S256', 'OPTIONAL_S256'].includes(input.pkce)) {
    errors.push(issue('pkce', 'invalid_combination', 'direct PKCE adapter must declare REQUIRED_S256 or OPTIONAL_S256'));
  }
  if (input.pkce === 'REQUIRED_S256' && input.redirectPolicy && input.redirectPolicy.kind === 'PROVIDER_CALLBACK') {
    errors.push(issue('redirectPolicy', 'invalid_combination', 'provider callback policy cannot require client PKCE without an explicit client flow'));
  }
  for (const [path, value] of [
    ['authorizationEndpoint', input.authorizationEndpoint],
    ['tokenEndpoint', input.tokenEndpoint],
    ['refreshEndpoint', input.refreshEndpoint],
    ['revocationEndpoint', input.revocationEndpoint],
    ['health.endpoint', input.health && input.health.endpoint],
  ]) {
    if (value !== undefined && value !== null) validateEndpoint(path, value, errors, input.evidenceStatus);
  }
  if (oauthMode && input.tokenPolicy && input.tokenPolicy.refresh !== 'NONE' && releaseEligible && !isNonEmptyString(input.refreshEndpoint)) {
    errors.push(issue('refreshEndpoint', 'required', 'OAuth adapter must explicitly declare refreshEndpoint'));
  }

  if (!isObject(input.tokenPolicy)) {
    errors.push(issue('tokenPolicy', 'required', 'tokenPolicy is required'));
  } else {
    for (const key of ['accessToken', 'refresh']) {
      if (!isNonEmptyString(input.tokenPolicy[key])) errors.push(issue(`tokenPolicy.${key}`, 'required', `${key} policy is required`));
    }
    if (typeof input.tokenPolicy.rotatesRefreshToken !== 'boolean') errors.push(issue('tokenPolicy.rotatesRefreshToken', 'invalid_type', 'rotatesRefreshToken must be boolean'));
    if (!isNonNegativeInteger(input.tokenPolicy.refreshReuseWindowSeconds)) errors.push(issue('tokenPolicy.refreshReuseWindowSeconds', 'invalid_value', 'refreshReuseWindowSeconds must be a non-negative integer'));
    if (typeof input.tokenPolicy.preserveRefreshTokenWhenOmitted !== 'boolean') errors.push(issue('tokenPolicy.preserveRefreshTokenWhenOmitted', 'invalid_type', 'preserveRefreshTokenWhenOmitted must be boolean'));
    if (typeof input.tokenPolicy.refreshFailureRequiresReauth !== 'boolean') errors.push(issue('tokenPolicy.refreshFailureRequiresReauth', 'invalid_type', 'refreshFailureRequiresReauth must be boolean'));
  }

  if (!isObject(input.health)) {
    errors.push(issue('health', 'required', 'health policy is required'));
  } else {
    if (!AUTHENTICATED_HEALTH_KINDS.includes(input.health.kind)) errors.push(issue('health.kind', 'invalid_value', `health.kind must be one of ${AUTHENTICATED_HEALTH_KINDS.join(', ')}`));
    if (!isNonEmptyString(input.health.endpoint)) errors.push(issue('health.endpoint', 'required', 'health.endpoint is required'));
    if (!HTTP_METHODS.includes(input.health.method)) errors.push(issue('health.method', 'invalid_value', `health.method must be one of ${HTTP_METHODS.join(', ')}`));
    if (!isPositiveInteger(input.health.timeoutMs)) errors.push(issue('health.timeoutMs', 'invalid_value', 'health.timeoutMs must be positive'));
    if (!Array.isArray(input.health.successStatuses) || !input.health.successStatuses.every(isPositiveInteger)) errors.push(issue('health.successStatuses', 'invalid_type', 'health.successStatuses must contain positive integers'));
    if (!Array.isArray(input.health.revokedStatuses) || !input.health.revokedStatuses.every(isPositiveInteger)) errors.push(issue('health.revokedStatuses', 'invalid_type', 'health.revokedStatuses must contain positive integers'));
    if (!Array.isArray(input.health.insufficientScopeStatuses) || !input.health.insufficientScopeStatuses.every(isPositiveInteger)) errors.push(issue('health.insufficientScopeStatuses', 'invalid_type', 'health.insufficientScopeStatuses must contain positive integers'));
    if (!isArrayOfStrings(input.health.requiredScopes || [])) errors.push(issue('health.requiredScopes', 'invalid_type', 'health.requiredScopes must be an array of strings'));
  }

  if (!isObject(input.revoke)) {
    errors.push(issue('revoke', 'required', 'revoke policy is required'));
  } else {
    if (typeof input.revoke.supported !== 'boolean') errors.push(issue('revoke.supported', 'invalid_type', 'revoke.supported must be boolean'));
    if (!REVOKE_ACCEPTS.includes(input.revoke.accepts)) errors.push(issue('revoke.accepts', 'invalid_value', `revoke.accepts must be one of ${REVOKE_ACCEPTS.join(', ')}`));
    if (typeof input.revoke.cascadesTokenFamily !== 'boolean' && input.revoke.cascadesTokenFamily !== 'UNKNOWN') errors.push(issue('revoke.cascadesTokenFamily', 'invalid_value', 'cascadesTokenFamily must be boolean or UNKNOWN'));
    if (typeof input.revoke.localClearAlways !== 'boolean') errors.push(issue('revoke.localClearAlways', 'invalid_type', 'revoke.localClearAlways must be boolean'));
    if (!input.revoke.supported && input.revoke.accepts !== 'NONE') errors.push(issue('revoke.accepts', 'invalid_combination', 'unsupported revoke must use accepts=NONE'));
    if (input.revoke.supported && !isNonEmptyString(input.revocationEndpoint)) errors.push(issue('revocationEndpoint', 'required', 'supported revoke requires revocationEndpoint'));
  }

  if (!Array.isArray(input.scopeCatalog) || (input.scopeCatalog.length === 0 && input.scopeModel !== 'WORKSPACE_SELECTION')) {
    errors.push(issue('scopeCatalog', 'invalid_type', 'scopeCatalog must be non-empty unless scopeModel is WORKSPACE_SELECTION'));
  } else if (input.scopeCatalog.length) validateScopeCatalog(input.scopeCatalog, errors);
  const declaredScopes = new Set((input.scopeCatalog || []).filter(isObject).map((scope) => scope.id));
  for (const [path, scopes] of [
    ['health.requiredScopes', input.health && input.health.requiredScopes],
  ]) {
    if (Array.isArray(scopes)) for (const scope of scopes) {
      if (!declaredScopes.has(scope)) errors.push(issue(path, 'unknown_scope', `scope '${scope}' is not declared in scopeCatalog`));
    }
  }

  if (input.enabledInRelease === true && !['ENABLED', 'DEVICE_VERIFIED'].includes(input.evidenceStatus)) {
    errors.push(issue('enabledInRelease', 'evidence_required', 'release enablement requires DEVICE_VERIFIED or ENABLED evidence'));
  }
  if (input.evidenceStatus === 'BLOCKED' && input.enabledInRelease === true) {
    errors.push(issue('enabledInRelease', 'blocked', 'blocked provider cannot be enabled in release'));
  }
  return errors;
}

function normalizeSpec(input) {
  const spec = clone(input);
  spec.authorizationParameters = { ...(spec.authorizationParameters || {}) };
  spec.officialDocs = [...(spec.officialDocs || [])];
  spec.scopeCatalog = (spec.scopeCatalog || []).map((scope) => ({
    implies: [],
    sensitive: false,
    restricted: false,
    ...scope,
    implies: [...(scope.implies || [])],
  }));
  spec.health = {
    requiredScopes: [],
    successStatuses: [200],
    revokedStatuses: [401],
    insufficientScopeStatuses: [403],
    ...spec.health,
    requiredScopes: [...(spec.health && spec.health.requiredScopes || [])],
    successStatuses: [...(spec.health && spec.health.successStatuses || [200])],
    revokedStatuses: [...(spec.health && spec.health.revokedStatuses || [401])],
    insufficientScopeStatuses: [...(spec.health && spec.health.insufficientScopeStatuses || [403])],
  };
  return freezeDeep(spec);
}

function scopeMap(spec) {
  return new Map(spec.scopeCatalog.map((scope) => [scope.id, scope]));
}

class ProviderAdapterRegistry {
  constructor(specs = []) {
    this._specs = new Map();
    for (const spec of specs) this.register(spec);
    Object.freeze(this);
  }

  register(input) {
    const errors = validateSpec(input);
    if (errors.length) return { ok: false, errors };
    if (this._specs.has(input.providerId)) {
      return { ok: false, errors: [issue('providerId', 'duplicate', `provider '${input.providerId}' is already registered`)] };
    }
    const spec = normalizeSpec(input);
    this._specs.set(spec.providerId, spec);
    return { ok: true, spec };
  }

  get(providerId) {
    return this._specs.get(providerId) || null;
  }

  requireEnabled(providerId) {
    const spec = this.get(providerId);
    if (!spec) throw new Error(`provider_not_registered:${providerId}`);
    if (!spec.enabledInRelease || !['ENABLED', 'DEVICE_VERIFIED'].includes(spec.evidenceStatus)) {
      throw new Error(`provider_not_enabled:${providerId}`);
    }
    return spec;
  }

  all() {
    return [...this._specs.values()];
  }

  allEnabled() {
    return this.all().filter((spec) => spec.enabledInRelease && ['ENABLED', 'DEVICE_VERIFIED'].includes(spec.evidenceStatus));
  }

  validateScopeRequest(providerId, requestedScopes) {
    const spec = this.get(providerId);
    if (!spec) return { ok: false, code: 'provider_not_registered', unknown: [], invalid: [] };
    const requested = uniqueStrings(requestedScopes || []);
    const known = scopeMap(spec);
    const unknown = requested.filter((scope) => !known.has(scope));
    const invalid = requested.filter((scope) => known.has(scope) && known.get(scope).permission === 'ADMIN' && spec.authMode === 'DIRECT_PKCE');
    return { ok: unknown.length === 0 && invalid.length === 0, unknown, invalid, requested };
  }

  validateGrantedScopes(providerId, requestedScopes, grantedScopes) {
    const spec = this.get(providerId);
    if (!spec) return { ok: false, code: 'provider_not_registered', missing: [...new Set(requestedScopes || [])], granted: [] };
    const requested = uniqueStrings(requestedScopes || []);
    const granted = uniqueStrings(grantedScopes || []);
    const grantedSet = new Set(granted);
    const missing = requested.filter((scope) => !grantedSet.has(scope));
    return { ok: missing.length === 0, missing, granted, requested };
  }

  mapError(providerId, input = {}) {
    const spec = this.get(providerId);
    if (!spec) return { code: 'provider_not_registered', retryable: false };
    const status = Number(input.status);
    const providerError = typeof input.providerError === 'string' ? input.providerError : '';
    const health = spec.health;
    if (health.revokedStatuses.includes(status) || providerError === 'invalid_grant' || providerError === 'invalid_token') {
      return { code: 'reauthorization_required', retryable: false };
    }
    if (health.insufficientScopeStatuses.includes(status) || providerError === 'insufficient_scope' || providerError === 'forbidden_scopes') {
      return { code: 'scope_insufficient', retryable: false };
    }
    if (status === 408 || status === 429 || status >= 500) return { code: 'provider_unavailable', retryable: true };
    if (providerError === 'invalid_client' || providerError === 'unauthorized_client') return { code: 'provider_rejected_client', retryable: false };
    return { code: 'provider_request_rejected', retryable: false };
  }

  canEnable(providerId) {
    const spec = this.get(providerId);
    if (!spec) return { ok: false, code: 'provider_not_registered', reasons: ['provider_not_registered'] };
    const reasons = [];
    if (!spec.enabledInRelease) reasons.push('release_disabled');
    if (!['DEVICE_VERIFIED', 'ENABLED'].includes(spec.evidenceStatus)) reasons.push('evidence_not_verified');
    if (spec.authMode !== 'LOCAL' && !spec.health) reasons.push('health_missing');
    return { ok: reasons.length === 0, reasons };
  }
}

function createProviderAdapterRegistry(specs = []) {
  return new ProviderAdapterRegistry(specs);
}

function fromLegacyProviderSpec(providerId, legacy) {
  if (!isObject(legacy)) throw new TypeError('legacy provider spec must be an object');
  const authMode = legacy.authMode || 'CONFIDENTIAL_BROKER';
  const scope = 'provider:default';
  const scopeCatalog = Array.isArray(legacy.scopeCatalog) ? legacy.scopeCatalog : [{ id: scope, permission: 'READ', description: 'Legacy provider scope placeholder', implies: [] }];
  return {
    contractVersion: CONTRACT_VERSION,
    providerId,
    adapterVersion: 1,
    providerName: providerId,
    authMode,
    authorizationEndpoint: legacy.authorizeUrl || `https://${providerId}.invalid/oauth/authorize`,
    tokenEndpoint: legacy.tokenUrl || undefined,
    refreshEndpoint: legacy.noRefresh ? undefined : (legacy.refreshUrl || legacy.tokenUrl || undefined),
    revocationEndpoint: legacy.revokeUrl || undefined,
    clientAuthentication: { kind: (legacy.tokenClientAuth || legacy.clientAuth) === 'basic' ? 'BASIC' : 'BODY' },
    revokeClientAuthentication: { kind: (legacy.revokeClientAuth || legacy.clientAuth) === 'basic' ? 'BASIC' : 'BODY' },
    pkce: legacy.pkcePolicy || (legacy.pkce ? 'OPTIONAL_S256' : 'UNVERIFIED'),
    pkceRequiredRedirectKinds: legacy.pkceRequiredRedirectKinds || [],
    redirectPolicy: { kind: 'HTTPS_APP_LINK', exact: true, hosts: [], },
    authorizationParameters: {},
    scopeModel: legacy.scopeModel,
    scopeCatalog,
    tokenPolicy: {
      accessToken: 'PROVIDER_DEFINED',
      refresh: legacy.noRefresh ? 'NONE' : 'PROVIDER_DEFINED',
      rotatesRefreshToken: Boolean(legacy.rotatesRefreshToken),
      refreshRotationPolicy: legacy.noRefresh ? 'NONE' : (legacy.refreshRotationPolicy || (legacy.rotatesRefreshToken ? 'ROTATES' : 'UNKNOWN')),
      refreshTokenSingleUse: Boolean(legacy.refreshTokenSingleUse),
      refreshReuseWindowSeconds: legacy.refreshGraceSeconds || 0,
      preserveRefreshTokenWhenOmitted: Boolean(legacy.preserveRefreshTokenWhenOmitted),
      refreshFailureRequiresReauth: true,
    },
    health: {
      kind: legacy.healthKind || 'AUTHENTICATED_PROBE', endpoint: legacy.healthUrl || `legacy-unverified:${providerId}`,
      method: legacy.healthMethod || 'GET', body: legacy.healthBody,
      requiredScopes: legacy.healthRequiredScopes || (scopeCatalog.length ? [scopeCatalog[0].id] : []),
      timeoutMs: 10000, successStatuses: [200], revokedStatuses: [401], insufficientScopeStatuses: [403],
    },
    revoke: {
      supported: !legacy.noRevoke && Boolean(legacy.revokeUrl),
      accepts: !legacy.noRevoke && legacy.revokeUrl ? (legacy.revokeAccepts || 'EITHER') : 'NONE',
      cascadesTokenFamily: legacy.revokeCascadesTokenFamily === true || legacy.revokeCascadesTokenFamily === false
        ? legacy.revokeCascadesTokenFamily : 'UNKNOWN',
      localClearAlways: true,
    },
    requestFormat: legacy.requestFormat || 'form',
    revokeRequestFormat: legacy.revokeRequestFormat || 'form',
    errorMappings: legacy.errorMappings || [],
    errorMapVersion: 1,
    // This is deliberately a non-URL marker. It lets migration tooling register the
    // legacy entry for diagnostics while evidenceStatus/enabledInRelease keep it disabled.
    officialDocs: legacy.officialDocs || [`legacy-unverified:${providerId}`],
    evidenceStatus: legacy.evidenceStatus || 'UNVERIFIED',
    enabledInRelease: false,
  };
}

module.exports = {
  CONTRACT_VERSION,
  AUTH_MODES,
  CLIENT_AUTH_KINDS,
  PKCE_POLICIES,
  EVIDENCE_STATUSES,
  PERMISSIONS,
  STORAGE_MODES,
  ProviderAdapterRegistry,
  createProviderAdapterRegistry,
  fromLegacyProviderSpec,
  validateSpec,
};
