'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const {
  ProviderAdapterRegistry,
  fromLegacyProviderSpec,
  validateSpec,
} = require('../broker/registry');

function spec(overrides = {}) {
  return {
    contractVersion: 1,
    providerId: 'example',
    adapterVersion: 1,
    providerName: 'Example Provider',
    authMode: 'CONFIDENTIAL_BROKER',
    authorizationEndpoint: 'https://example.test/oauth/authorize',
    tokenEndpoint: 'https://example.test/oauth/token',
    refreshEndpoint: 'https://example.test/oauth/token',
    clientAuthentication: { kind: 'BODY' },
    pkce: 'UNVERIFIED',
    redirectPolicy: { kind: 'HTTPS_APP_LINK', exact: true, hosts: ['airi.example.test'] },
    authorizationParameters: {},
    scopeCatalog: [
      { id: 'items:read', permission: 'READ', description: 'Read items', implies: [] },
      { id: 'items:write', permission: 'WRITE', description: 'Write items', implies: [] },
    ],
    tokenPolicy: {
      accessToken: 'PROVIDER_DEFINED',
      refresh: 'PROVIDER_DEFINED',
      rotatesRefreshToken: true,
      refreshReuseWindowSeconds: 0,
      preserveRefreshTokenWhenOmitted: true,
      refreshFailureRequiresReauth: true,
    },
    health: {
      kind: 'AUTHENTICATED_PROBE',
      endpoint: 'https://api.example.test/v1/me',
      method: 'GET',
      requiredScopes: ['items:read'],
      timeoutMs: 10000,
      successStatuses: [200],
      revokedStatuses: [401],
      insufficientScopeStatuses: [403],
    },
    revocationEndpoint: 'https://example.test/oauth/revoke',
    revoke: {
      supported: true,
      accepts: 'EITHER',
      cascadesTokenFamily: 'UNKNOWN',
      localClearAlways: true,
    },
    errorMapVersion: 1,
    officialDocs: ['https://docs.example.test/oauth'],
    evidenceStatus: 'DEVICE_VERIFIED',
    enabledInRelease: true,
    ...overrides,
  };
}

test('valid spec registers and is immutable to callers', () => {
  const registry = new ProviderAdapterRegistry();
  const result = registry.register(spec());
  assert.equal(result.ok, true);
  assert.equal(registry.get('example').providerName, 'Example Provider');
  assert.throws(() => { registry.get('example').providerName = 'mutated'; }, TypeError);
  assert.equal(registry.get('example').providerName, 'Example Provider');
});

test('contract version and transport endpoints are mandatory', () => {
  const missingVersion = validateSpec(spec({ contractVersion: 99 }));
  assert.ok(missingVersion.some((error) => error.path === 'contractVersion'));
  const insecure = validateSpec(spec({ health: { ...spec().health, endpoint: 'http://api.example.test/health' } }));
  assert.ok(insecure.some((error) => error.path === 'health.endpoint' && error.code === 'invalid_url'));
  const noRefresh = validateSpec(spec({ refreshEndpoint: undefined }));
  assert.ok(noRefresh.some((error) => error.path === 'refreshEndpoint' && error.code === 'required'));
});

test('supported revoke cannot omit its endpoint', () => {
  const errors = validateSpec(spec({ revocationEndpoint: undefined }));
  assert.ok(errors.some((error) => error.path === 'revocationEndpoint' && error.code === 'required'));
});

test('duplicate provider ids are rejected', () => {
  const registry = new ProviderAdapterRegistry([spec()]);
  const result = registry.register(spec());
  assert.equal(result.ok, false);
  assert.equal(result.errors[0].code, 'duplicate');
});

test('release enablement requires verified evidence', () => {
  const errors = validateSpec(spec({ evidenceStatus: 'DOCS_VERIFIED', enabledInRelease: true }));
  assert.ok(errors.some((error) => error.code === 'evidence_required'));
});

test('direct PKCE cannot declare unsupported PKCE', () => {
  const errors = validateSpec(spec({
    authMode: 'DIRECT_PKCE',
    pkce: 'UNSUPPORTED',
  }));
  assert.ok(errors.some((error) => error.path === 'pkce' && error.code === 'invalid_combination'));
});

test('scope request rejects unknown scopes without granting write implicitly', () => {
  const registry = new ProviderAdapterRegistry([spec()]);
  assert.deepEqual(registry.validateScopeRequest('example', ['items:read', 'items:missing']), {
    ok: false,
    unknown: ['items:missing'],
    invalid: [],
    requested: ['items:read', 'items:missing'],
  });
  assert.deepEqual(registry.validateGrantedScopes('example', ['items:write'], ['items:read']), {
    ok: false,
    missing: ['items:write'],
    granted: ['items:read'],
    requested: ['items:write'],
  });
});

test('error mapping uses stable AIRI codes', () => {
  const registry = new ProviderAdapterRegistry([spec()]);
  assert.deepEqual(registry.mapError('example', { status: 401 }), {
    code: 'reauthorization_required', retryable: false,
  });
  assert.deepEqual(registry.mapError('example', { status: 429 }), {
    code: 'provider_unavailable', retryable: true,
  });
  assert.deepEqual(registry.mapError('example', { status: 403 }), {
    code: 'scope_insufficient', retryable: false,
  });
});

test('requireEnabled refuses unverified or disabled providers', () => {
  const registry = new ProviderAdapterRegistry([spec({ providerId: 'disabled', evidenceStatus: 'UNVERIFIED', enabledInRelease: false })]);
  assert.throws(() => registry.requireEnabled('disabled'), /provider_not_enabled:disabled/);
  assert.equal(registry.canEnable('disabled').ok, false);
});

test('legacy provider specs are imported as disabled unverified contracts', () => {
  const legacy = fromLegacyProviderSpec('box', {
    tokenUrl: 'https://api.box.com/oauth2/token',
    revokeUrl: 'https://api.box.com/oauth2/revoke',
    clientAuth: 'body',
    pkce: false,
    rotatesRefreshToken: true,
  });
  const registry = new ProviderAdapterRegistry();
  const result = registry.register(legacy);
  assert.equal(result.ok, true);
  assert.equal(registry.get('box').evidenceStatus, 'UNVERIFIED');
  assert.equal(registry.get('box').enabledInRelease, false);
  assert.throws(() => registry.requireEnabled('box'), /provider_not_enabled:box/);
});
