'use strict';

const fs = require('node:fs');
const path = require('node:path');

const MANIFEST_PATH = 'docs/p5/provider-evidence-manifest.json';
const REGISTRY_PATH = 'functions/broker/providers.js';
const ALLOWED_EVIDENCE = new Set(['UNVERIFIED', 'DOCS_VERIFIED', 'DEVICE_VERIFIED', 'ENABLED', 'BLOCKED']);
const CONTRACTS = ['scope', 'health', 'revoke', 'errors'];

function canonical(value) {
  if (Array.isArray(value)) return value.map(canonical);
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.keys(value).sort().map((key) => [key, canonical(value[key])]));
  }
  return value;
}

function same(a, b) {
  return JSON.stringify(canonical(a)) === JSON.stringify(canonical(b));
}

function nonEmpty(value) {
  return typeof value === 'string' && value.trim().length > 0;
}

function isHttps(value) {
  try { return new URL(value).protocol === 'https:'; } catch { return false; }
}

function repositoryFile(root, relativePath) {
  if (!nonEmpty(relativePath)) return null;
  const target = path.resolve(root, relativePath);
  const relative = path.relative(root, target);
  if (relative.startsWith('..') || path.isAbsolute(relative) || !fs.existsSync(target) || !fs.statSync(target).isFile()) return null;
  return target;
}

function hasTestReference(root, ref, providerId) {
  if (!ref || typeof ref !== 'object' || !nonEmpty(ref.path) || !nonEmpty(ref.testName) ||
      !ref.testName.toLowerCase().includes(providerId.toLowerCase())) return false;
  const target = repositoryFile(root, ref.path);
  if (!target) return false;
  const contents = fs.readFileSync(target, 'utf8');
  return contents.includes(`test('${ref.testName}'`) || contents.includes(`test("${ref.testName}"`);
}

function checkContract(providerId, kind, contract, entry, errors) {
  const at = `providers.${providerId}.contracts.${kind}`;
  if (!contract || typeof contract !== 'object' || Array.isArray(contract)) {
    errors.push(`${at}: missing or malformed contract`);
    return;
  }
  if (!['MISSING', 'UNVERIFIED', 'VERIFIED'].includes(contract.status)) errors.push(`${at}.status: invalid status`);
  if (!Array.isArray(contract.officialDocsRefs)) errors.push(`${at}.officialDocsRefs: must be an array`);
  if (contract.status !== 'VERIFIED') return;

  const docs = entry.officialDocs;
  const urls = docs && Array.isArray(docs.officialHttpsUrls) ? docs.officialHttpsUrls : [];
  if (!Array.isArray(contract.officialDocsRefs) || contract.officialDocsRefs.length === 0 ||
      contract.officialDocsRefs.some((url) => !urls.includes(url))) {
    errors.push(`${at}: verified contract must cite verified official HTTPS documentation`);
  }
  if (kind === 'scope' && (!Array.isArray(contract.scopes) || contract.scopes.some((scope) => !nonEmpty(scope)) ||
      (contract.scopes.length === 0 && !(contract.scopeModel === 'WORKSPACE_SELECTION' && entry.sourceSnapshot.scopeModel === 'WORKSPACE_SELECTION')))) {
    errors.push(`${at}: verified scope contract requires declared scopes or documented WORKSPACE_SELECTION`);
  }
  if (kind === 'health' && (!isHttps(contract.endpoint) || !['GET', 'POST'].includes(contract.method) ||
      !Array.isArray(contract.successStatuses) || contract.successStatuses.length === 0 ||
      !Array.isArray(contract.failureStatuses) || contract.failureStatuses.length === 0)) {
    errors.push(`${at}: verified health contract requires HTTPS endpoint, method, success and failure status declarations`);
  }
  if (kind === 'revoke' && (typeof contract.supported !== 'boolean' || !nonEmpty(contract.behavior) ||
      (contract.supported && !isHttps(contract.endpoint)))) {
    errors.push(`${at}: verified revoke contract requires support decision, behavior, and HTTPS endpoint when supported`);
  }
  if (kind === 'errors' && (!Array.isArray(contract.mappings) || contract.mappings.length === 0 ||
      contract.mappings.some((mapping) => !mapping || !nonEmpty(mapping.providerCondition) || !nonEmpty(mapping.airiCode)))) {
    errors.push(`${at}: verified error contract requires at least one provider-to-AIRI error mapping`);
  }
}

function checkProvider(root, providerId, source, entry, errors) {
  const at = `providers.${providerId}`;
  if (!entry || typeof entry !== 'object' || Array.isArray(entry)) {
    errors.push(`${at}: missing or malformed evidence entry`);
    return;
  }
  if (entry.providerId !== providerId) errors.push(`${at}.providerId: does not match registry key`);
  if (!same(entry.sourceSnapshot, source)) errors.push(`${at}.sourceSnapshot: registry/source drift`);
  if (!ALLOWED_EVIDENCE.has(entry.evidenceStatus)) errors.push(`${at}.evidenceStatus: invalid evidence state`);
  if (!['READY', 'BLOCKED'].includes(entry.releaseStatus)) errors.push(`${at}.releaseStatus: invalid release state`);
  if (typeof entry.enabledInRelease !== 'boolean') errors.push(`${at}.enabledInRelease: must be boolean`);
  if (!Array.isArray(entry.blockedReasons)) errors.push(`${at}.blockedReasons: must be an array`);
  if (entry.releaseStatus === 'BLOCKED' && (!Array.isArray(entry.blockedReasons) || entry.blockedReasons.length === 0)) {
    errors.push(`${at}.blockedReasons: blocked providers must state at least one blocker`);
  }

  const docs = entry.officialDocs;
  if (!docs || typeof docs !== 'object' || !['MISSING', 'UNVERIFIED', 'VERIFIED'].includes(docs.status) ||
      !(docs.verificationSource === null || docs.verificationSource === 'OFFICIAL_PROVIDER_PUBLISHER') ||
      !Array.isArray(docs.officialHttpsUrls) || !(docs.checkedAt === null || nonEmpty(docs.checkedAt))) {
    errors.push(`${at}.officialDocs: missing or malformed documentation evidence`);
  } else {
    for (const url of docs.officialHttpsUrls) {
      if (!isHttps(url)) errors.push(`${at}.officialDocs.officialHttpsUrls: only HTTPS URLs are allowed`);
    }
    if (docs.status === 'VERIFIED' && (!docs.officialHttpsUrls.length || !docs.checkedAt ||
        docs.verificationSource !== 'OFFICIAL_PROVIDER_PUBLISHER')) {
      errors.push(`${at}.officialDocs: verified docs require official publisher HTTPS URLs and checkedAt`);
    }
    const declaredUrls = Array.isArray(source.officialDocs) ? source.officialDocs : [];
    if (source.docsChecked === true && (docs.status !== 'VERIFIED' || declaredUrls.length === 0 ||
        declaredUrls.length !== docs.officialHttpsUrls.length || declaredUrls.some((url) => !docs.officialHttpsUrls.includes(url)))) {
      errors.push(`${at}.officialDocs: docsChecked=true requires a reviewed manifest entry for every declared official URL`);
    }
  }

  if (!entry.contracts || typeof entry.contracts !== 'object' || Array.isArray(entry.contracts)) {
    errors.push(`${at}.contracts: missing or malformed contract declarations`);
  } else {
    for (const kind of CONTRACTS) checkContract(providerId, kind, entry.contracts[kind], entry, errors);
  }

  const tests = entry.lifecycleTests;
  if (!tests || typeof tests !== 'object' || !['MISSING', 'SHARED_CONTRACT_ONLY', 'LOCAL_CONTRACT_TESTED', 'PROVIDER_VERIFIED'].includes(tests.status) ||
      typeof tests.providerSpecific !== 'boolean' || !Array.isArray(tests.references)) {
    errors.push(`${at}.lifecycleTests: missing or malformed lifecycle-test evidence`);
  } else {
    for (const ref of tests.references) {
      if (!ref || typeof ref !== 'object' || !nonEmpty(ref.path) || !nonEmpty(ref.testName)) {
        errors.push(`${at}.lifecycleTests.references: malformed test reference`);
      } else if (!hasTestReference(root, ref, providerId)) {
        errors.push(`${at}.lifecycleTests.references: missing test or non-provider-specific test reference (${ref.path} :: ${ref.testName})`);
      }
    }
  }

  const device = entry.deviceVerification;
  if (!device || typeof device !== 'object' || !['MISSING', 'DEVICE_VERIFIED'].includes(device.status) ||
      typeof device.credentialed !== 'boolean' || !(device.evidenceRef === null || nonEmpty(device.evidenceRef))) {
    errors.push(`${at}.deviceVerification: missing or malformed device evidence`);
  }
  const credentials = entry.credentials;
  if (!credentials || typeof credentials !== 'object' || typeof credentials.providerCredentialsAvailable !== 'boolean' ||
      typeof credentials.realDeviceAvailable !== 'boolean') {
    errors.push(`${at}.credentials: missing or malformed availability declaration`);
  }

  const activating = entry.enabledInRelease === true || ['DEVICE_VERIFIED', 'ENABLED'].includes(entry.evidenceStatus);
  if (!activating) {
    if (entry.releaseStatus !== 'BLOCKED') errors.push(`${at}: non-enabled legacy provider must remain release BLOCKED`);
    if (entry.evidenceStatus === 'UNVERIFIED' && source.docsChecked !== false) {
      errors.push(`${at}: UNVERIFIED provider must keep docsChecked false`);
    }
    return;
  }

  if (entry.enabledInRelease !== true || !['DEVICE_VERIFIED', 'ENABLED'].includes(entry.evidenceStatus) || entry.releaseStatus !== 'READY') {
    errors.push(`${at}: activation requires READY + enabledInRelease + DEVICE_VERIFIED/ENABLED state`);
  }
  if (source.docsChecked !== true) errors.push(`${at}: activation requires source docsChecked=true`);
  if (!docs || docs.status !== 'VERIFIED' || docs.verificationSource !== 'OFFICIAL_PROVIDER_PUBLISHER' ||
      !Array.isArray(docs.officialHttpsUrls) || docs.officialHttpsUrls.length === 0 ||
      docs.officialHttpsUrls.some((url) => !isHttps(url)) || !docs.checkedAt) {
    errors.push(`${at}: activation requires verified official HTTPS documentation`);
  }
  for (const kind of CONTRACTS) {
    if (!entry.contracts || !entry.contracts[kind] || entry.contracts[kind].status !== 'VERIFIED') {
      errors.push(`${at}: activation requires verified ${kind} contract`);
    }
  }
  if (!tests || tests.status !== 'PROVIDER_VERIFIED' || tests.providerSpecific !== true ||
      !Array.isArray(tests.references) || tests.references.length === 0) {
    errors.push(`${at}: activation requires provider-specific lifecycle tests`);
  }
  if (!device || device.status !== 'DEVICE_VERIFIED' || device.credentialed !== true || !device.evidenceRef) {
    errors.push(`${at}: activation requires real credentialed device evidence`);
  } else if (!repositoryFile(root, device.evidenceRef)) {
    errors.push(`${at}: device evidence reference must resolve to an existing repository file`);
  }
  if (!credentials || credentials.providerCredentialsAvailable !== true || credentials.realDeviceAvailable !== true) {
    errors.push(`${at}: activation requires provider credentials and a real device`);
  }
}

function validateEvidence({ root, providers, manifest, requestedProviders = [] }) {
  const errors = [];
  if (!manifest || typeof manifest !== 'object' || manifest.manifestKind !== 'airi-legacy-provider-evidence' || manifest.schemaVersion !== 1) {
    return { ok: false, errors: ['manifest: invalid kind or schemaVersion'], providerCount: 0, enabledCount: 0, blockedCount: 0 };
  }
  if (!providers || typeof providers !== 'object' || Array.isArray(providers)) {
    return { ok: false, errors: ['registry: provider map is malformed'], providerCount: 0, enabledCount: 0, blockedCount: 0 };
  }
  if (!manifest.providers || typeof manifest.providers !== 'object' || Array.isArray(manifest.providers)) {
    return { ok: false, errors: ['manifest.providers: must be an object'], providerCount: Object.keys(providers).length, enabledCount: 0, blockedCount: 0 };
  }
  const registryIds = Object.keys(providers).sort();
  const manifestIds = Object.keys(manifest.providers).sort();
  for (const id of registryIds) if (!Object.hasOwn(manifest.providers, id)) errors.push(`manifest.providers: missing registry provider ${id}`);
  for (const id of manifestIds) if (!Object.hasOwn(providers, id)) errors.push(`manifest.providers: unknown provider ${id}`);
  for (const id of registryIds) checkProvider(root, id, providers[id], manifest.providers[id], errors);

  for (const id of requestedProviders) {
    if (!Object.hasOwn(providers, id)) errors.push(`BROKER_ENABLED_PROVIDERS: unknown provider ${id}`);
    else if (!manifest.providers[id] || manifest.providers[id].enabledInRelease !== true ||
        !['DEVICE_VERIFIED', 'ENABLED'].includes(manifest.providers[id].evidenceStatus)) {
      errors.push(`BROKER_ENABLED_PROVIDERS: ${id} requested but release evidence is not enabled/DEVICE_VERIFIED`);
    }
  }
  const entries = Object.values(manifest.providers);
  return {
    ok: errors.length === 0,
    errors,
    providerCount: registryIds.length,
    enabledCount: entries.filter((entry) => entry && entry.enabledInRelease === true).length,
    blockedCount: entries.filter((entry) => entry && entry.releaseStatus === 'BLOCKED').length,
  };
}

function loadAndRun(root = path.resolve(__dirname, '..')) {
  const { PROVIDERS } = require(path.join(root, REGISTRY_PATH));
  const manifest = JSON.parse(fs.readFileSync(path.join(root, MANIFEST_PATH), 'utf8'));
  const requestedProviders = (process.env.BROKER_ENABLED_PROVIDERS || '').split(',').map((id) => id.trim()).filter(Boolean);
  return validateEvidence({ root, providers: PROVIDERS, manifest, requestedProviders });
}

function main() {
  const result = loadAndRun();
  if (process.argv.includes('--json')) {
    process.stdout.write(`${JSON.stringify({ gate: 'provider-evidence', ...result }, null, 2)}\n`);
  } else if (result.ok) {
    process.stdout.write(`PROVIDER EVIDENCE GATE PASS: ${result.providerCount} providers; ${result.blockedCount} blocked; ${result.enabledCount} enabled. No live/device proof is inferred.\n`);
  } else {
    process.stderr.write(`PROVIDER EVIDENCE GATE FAIL: ${result.errors.length} issue(s)\n${result.errors.map((error) => `- ${error}`).join('\n')}\n`);
  }
  if (!result.ok) process.exitCode = 1;
}

if (require.main === module) main();
module.exports = { validateEvidence, loadAndRun };
