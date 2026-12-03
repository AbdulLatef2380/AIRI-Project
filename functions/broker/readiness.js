'use strict';

const REQUIRED_CHECKS = Object.freeze(['docs', 'contract', 'scopes', 'health', 'errors', 'permissions', 'tests', 'evidence', 'owner']);
const ISO_DATE = /^\d{4}-\d{2}-\d{2}(T.*)?$/;
function dateOk(value) { return typeof value === 'string' && ISO_DATE.test(value) && !Number.isNaN(Date.parse(value)); }
function checkProviderReadiness(spec, { now = new Date() } = {}) {
  const failures = [];
  if (!spec || typeof spec !== 'object') return { ok: false, failures: ['spec'] };
  const checks = spec.readiness || {};
  const required = {
    docs: spec.docsChecked === true && Array.isArray(spec.officialDocs) && spec.officialDocs.length > 0 && dateOk(spec.docsCheckedAt),
    contract: Number.isInteger(spec.contractVersion) && spec.contractVersion > 0,
    scopes: Array.isArray(spec.scopeCatalog) && (spec.scopeCatalog.length > 0 || spec.scopeModel === 'WORKSPACE_SELECTION'),
    health: !!spec.healthUrl || !!spec.health,
    errors: Array.isArray(spec.errorMappings) && spec.errorMappings.length > 0,
    permissions: Array.isArray(spec.scopeCatalog) && spec.scopeCatalog.every((s) => s && typeof s.permission === 'string'),
    tests: checks.tests === true,
    evidence: ['DEVICE_VERIFIED', 'ENABLED'].includes(spec.evidenceStatus) && spec.enabledInRelease === true,
    owner: typeof checks.owner === 'string' && checks.owner.trim().length > 0,
  };
  for (const name of REQUIRED_CHECKS) if (!required[name]) failures.push(name);
  const deprecation = spec.deprecation;
  if (deprecation) {
    if (!dateOk(deprecation.sunsetDate) || typeof deprecation.owner !== 'string' || !deprecation.replacement) failures.push('deprecation_metadata');
    else if (Date.parse(deprecation.sunsetDate) <= now.getTime() && deprecation.decision !== 'MIGRATED') failures.push('deprecation_expired');
  }
  return { ok: failures.length === 0, failures, checks: required };
}
function validateCatalog(specs, options) {
  const results = Object.fromEntries(Object.entries(specs || {}).map(([id, spec]) => [id, checkProviderReadiness(spec, options)]));
  return { ok: Object.values(results).every((result) => result.ok), results };
}
module.exports = { REQUIRED_CHECKS, checkProviderReadiness, validateCatalog };
