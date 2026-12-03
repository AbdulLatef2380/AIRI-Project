'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { PROVIDERS } = require('../broker/providers');
const { validateEvidence } = require('../../scripts/provider_evidence_gate');
const baseline = require('../../docs/p5/provider-evidence-manifest.json');
const repositoryRoot = path.resolve(__dirname, '..', '..');

const clone = (value) => JSON.parse(JSON.stringify(value));

function tempRoot() {
  return fs.mkdtempSync(path.join(os.tmpdir(), 'airi-provider-evidence-'));
}

function validEnabledFixture(root) {
  const providers = clone(PROVIDERS);
  const manifest = clone(baseline);
  const providerId = 'box';
  const source = providers[providerId];
  source.docsChecked = true;
  const entry = manifest.providers[providerId];
  const doc = 'https://developer.box.com/guides/oauth2';
  source.officialDocs = [doc];
  entry.sourceSnapshot = clone(source);
  entry.evidenceStatus = 'DEVICE_VERIFIED';
  entry.releaseStatus = 'READY';
  entry.enabledInRelease = true;
  entry.blockedReasons = [];
  entry.officialDocs = {
    status: 'VERIFIED',
    verificationSource: 'OFFICIAL_PROVIDER_PUBLISHER',
    officialHttpsUrls: [doc],
    checkedAt: '2026-12-02T00:00:00Z',
  };
  entry.contracts = {
    scope: { status: 'VERIFIED', scopes: ['item_read'], officialDocsRefs: [doc] },
    health: { status: 'VERIFIED', endpoint: 'https://api.box.com/2.0/users/me', method: 'GET', successStatuses: [200], failureStatuses: [401, 403, 500], officialDocsRefs: [doc] },
    revoke: { status: 'VERIFIED', supported: false, endpoint: null, behavior: 'Provider revoke unsupported; local credential clear is mandatory.', officialDocsRefs: [doc] },
    errors: { status: 'VERIFIED', mappings: [{ providerCondition: 'invalid_grant', airiCode: 'reauthorization_required' }], officialDocsRefs: [doc] },
  };
  const testPath = 'functions/test/box.lifecycle.test.js';
  const title = 'box lifecycle exchange refresh revoke and disconnect';
  const conformancePath = 'functions/test/provider-conformance.test.js';
  const conformanceTarget = path.join(root, conformancePath);
  fs.mkdirSync(path.dirname(conformanceTarget), { recursive: true });
  fs.copyFileSync(path.join(repositoryRoot, conformancePath), conformanceTarget);
  const target = path.join(root, testPath);
  fs.mkdirSync(path.dirname(target), { recursive: true });
  fs.writeFileSync(target, `test('${title}', async () => {});\n`);
  entry.lifecycleTests = { status: 'PROVIDER_VERIFIED', providerSpecific: true, references: [{ path: testPath, testName: title }] };
  const evidencePath = path.join(root, 'evidence/box-device.json');
  fs.mkdirSync(path.dirname(evidencePath), { recursive: true });
  fs.writeFileSync(evidencePath, '{"proof":"synthetic test fixture only"}\n');
  entry.deviceVerification = { status: 'DEVICE_VERIFIED', credentialed: true, evidenceRef: 'evidence/box-device.json' };
  entry.credentials = { providerCredentialsAvailable: true, realDeviceAvailable: true };
  return { providers, manifest, providerId };
}

test('baseline manifest covers every legacy provider and keeps all explicitly blocked', () => {
  const result = validateEvidence({ root: repositoryRoot, providers: PROVIDERS, manifest: baseline });
  assert.deepEqual(result, { ok: true, errors: [], providerCount: 9, enabledCount: 0, blockedCount: 9 });
  for (const [id, evidence] of Object.entries(baseline.providers)) {
    assert.equal(evidence.evidenceStatus, 'DOCS_VERIFIED', id);
    assert.equal(evidence.releaseStatus, 'BLOCKED', id);
    assert.equal(evidence.enabledInRelease, false, id);
    assert.equal(evidence.sourceSnapshot.docsChecked, true, id);
    assert.equal(evidence.officialDocs.status, 'VERIFIED', id);
    assert.equal(evidence.credentials.providerCredentialsAvailable, false, id);
    assert.equal(evidence.credentials.realDeviceAvailable, false, id);
  }
});

test('source or provider inventory drift fails against the canonical snapshots', () => {
  const changed = clone(PROVIDERS);
  changed.box.tokenUrl = 'https://unexpected.example/token';
  let result = validateEvidence({ root: repositoryRoot, providers: changed, manifest: baseline });
  assert.equal(result.ok, false);
  assert.ok(result.errors.some((error) => error.includes('providers.box.sourceSnapshot: registry/source drift')));

  const added = { ...PROVIDERS, invented_provider: { docsChecked: false } };
  result = validateEvidence({ root: repositoryRoot, providers: added, manifest: baseline });
  assert.equal(result.ok, false);
  assert.ok(result.errors.some((error) => error.includes('missing registry provider invented_provider')));
});

test('missing entries, malformed docs and malformed contracts fail deterministically', () => {
  const missing = clone(baseline);
  delete missing.providers.box;
  let result = validateEvidence({ root: repositoryRoot, providers: PROVIDERS, manifest: missing });
  assert.equal(result.ok, false);
  assert.ok(result.errors.some((error) => error.includes('missing registry provider box')));

  const malformed = clone(baseline);
  malformed.providers.box.officialDocs.status = 'TRUST_ME';
  malformed.providers.box.contracts.health = null;
  result = validateEvidence({ root: repositoryRoot, providers: PROVIDERS, manifest: malformed });
  assert.equal(result.ok, false);
  assert.ok(result.errors.some((error) => error.includes('providers.box.officialDocs: missing or malformed')));
  assert.ok(result.errors.some((error) => error.includes('providers.box.contracts.health: missing or malformed')));
});

test('an environment attempt to enable a blocked provider fails closed', () => {
  const result = validateEvidence({ root: repositoryRoot, providers: PROVIDERS, manifest: baseline, requestedProviders: ['box'] });
  assert.equal(result.ok, false);
  assert.ok(result.errors.some((error) => error.includes('BROKER_ENABLED_PROVIDERS: box requested')));
});

test('any evidence-state or enablement attempt without verified docs/contracts/device proof is rejected', () => {
  const root = tempRoot();
  try {
    const fixture = validEnabledFixture(root);
    const { providers, manifest, providerId } = fixture;
    const run = () => validateEvidence({ root, providers, manifest });
    const initialResult = run();
    assert.equal(initialResult.ok, true, `complete synthetic fixture should satisfy the structural contract: ${initialResult.errors.join('; ')}`);

    manifest.providers[providerId].officialDocs.officialHttpsUrls = ['http://developer.box.com/oauth'];
    assert.equal(run().ok, false, 'non-HTTPS documentation cannot satisfy activation');
    manifest.providers[providerId].officialDocs.officialHttpsUrls = ['https://developer.box.com/guides/oauth2'];

    manifest.providers[providerId].contracts.scope.scopes = [];
    assert.ok(run().errors.some((error) => error.includes('verified scope contract requires declared scopes')));
    manifest.providers[providerId].contracts.scope.scopes = ['item_read'];
    manifest.providers[providerId].contracts.health.endpoint = 'http://api.box.com/me';
    assert.ok(run().errors.some((error) => error.includes('verified health contract requires HTTPS endpoint')));
    manifest.providers[providerId].contracts.health.endpoint = 'https://api.box.com/2.0/users/me';
    manifest.providers[providerId].contracts.revoke.status = 'MISSING';
    assert.ok(run().errors.some((error) => error.includes('activation requires verified revoke contract')));
    manifest.providers[providerId].contracts.revoke.status = 'VERIFIED';

    manifest.providers[providerId].lifecycleTests.references[0].testName = 'box lifecycle test that does not exist';
    assert.ok(run().errors.some((error) => error.includes('lifecycleTests.references: missing test')));
    manifest.providers[providerId].lifecycleTests.references[0].testName = 'box lifecycle exchange refresh revoke and disconnect';

    manifest.providers[providerId].deviceVerification.evidenceRef = 'evidence/not-present.json';
    assert.ok(run().errors.some((error) => error.includes('device evidence reference must resolve to an existing repository file')));
    manifest.providers[providerId].deviceVerification.evidenceRef = 'evidence/box-device.json';

    providers[providerId].docsChecked = false;
    manifest.providers[providerId].sourceSnapshot = clone(providers[providerId]);
    assert.ok(run().errors.some((error) => error.includes('activation requires source docsChecked=true')));
    providers[providerId].docsChecked = true;
    manifest.providers[providerId].sourceSnapshot = clone(providers[providerId]);

    manifest.providers[providerId].evidenceStatus = 'UNVERIFIED';
    assert.ok(run().errors.some((error) => error.includes('activation requires READY + enabledInRelease + DEVICE_VERIFIED/ENABLED state')));
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
});
