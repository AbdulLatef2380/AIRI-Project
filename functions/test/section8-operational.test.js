'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { createOperationalMetrics } = require('../broker/operational');
const { createQuotaPolicy, validateLimits } = require('../broker/quotas');
const { exportMetadata, restoreMetadata } = require('../broker/recovery');
const { validateCostPlan, LIMITS } = require('../broker/cost-limits');
const { checkProviderReadiness } = require('../broker/readiness');

test('operational metrics emit only safe bounded labels and never throw', () => {
  const events = []; const metrics = createOperationalMetrics({ sink: (event) => events.push(event), clock: () => 123 });
  metrics.reauth({ provider: 'box', token: 'must_not_be_logged', 'bad key': 'x' });
  assert.equal(events.length, 1); assert.deepEqual(events[0].labels, { provider: 'box' });
  assert.equal(metrics.emit('secret_dump', {}), false);
});

test('quota policy enforces per-subject windows and releases concurrency', () => {
  let now = 0; const policy = createQuotaPolicy({ limits: { subjectPerMinute: 1, projectPerMinute: 5, providerPerMinute: 5, concurrent: 1, connection: 2 }, clock: () => now });
  const first = policy.acquire({ subjectId: 'u', projectId: 'p', providerId: 'box', connectionId: 'c' }); assert.equal(first.ok, true);
  assert.equal(policy.acquire({ subjectId: 'u', projectId: 'p', providerId: 'box', connectionId: 'c' }).ok, false);
  first.release(); now = 60000; assert.equal(policy.acquire({ subjectId: 'u', projectId: 'p', providerId: 'box', connectionId: 'c' }).ok, true);
});

test('recovery exports only metadata and restores one tenant', () => {
  const bundle = exportMetadata([{ connectionId: 'c', providerId: 'box', subjectUid: 'u', serverProjectId: 'p', tokenStorageMode: 'SERVER_VAULT', vaultReference: 'projects/p/secrets/box-c' }], { tenantId: 'p', generatedAt: '2026-12-03T00:00:00Z' });
  assert.deepEqual(restoreMetadata(bundle, { tenantId: 'p' })[0].connectionId, 'c');
  assert.throws(() => restoreMetadata(bundle, { tenantId: 'other' }), /invalid_recovery_bundle/);
  assert.throws(() => exportMetadata([{ token: 'raw' }], { tenantId: 'p' }), /plaintext_secret_field_rejected/);
});

test('cost plan fails above documented platform limits and remains deployment-unproven', () => {
  assert.equal(validateCostPlan({ callablePayloadBytes: 1, firestoreBatchWrites: 1, firestoreDocumentBytes: 1, functionTimeoutSeconds: 1, functionMemoryMb: 1 }).ok, true);
  const bad = validateCostPlan({ callablePayloadBytes: LIMITS.maxCallablePayloadBytes + 1, firestoreBatchWrites: 1, firestoreDocumentBytes: 1, functionTimeoutSeconds: 1, functionMemoryMb: 1 });
  assert.equal(bad.ok, false); assert.equal(bad.deploymentEvidence, 'NOT_RUN');
  assert.equal(validateLimits({ subjectPerMinute: 0 }).ok, false);
});

test('readiness gate requires dated docs, owner, tests, evidence and explicit contracts', () => {
  const result = checkProviderReadiness({ docsChecked: true, docsCheckedAt: '2026-12-03', officialDocs: ['https://example.test/docs'], contractVersion: 1, scopeCatalog: [{ permission: 'READ' }], healthUrl: 'https://example.test/health', errorMappings: [{}], evidenceStatus: 'DOCS_VERIFIED', enabledInRelease: false, readiness: { owner: 'team', tests: false } });
  assert.equal(result.ok, false); assert.ok(result.failures.includes('tests')); assert.ok(result.failures.includes('evidence'));
});
