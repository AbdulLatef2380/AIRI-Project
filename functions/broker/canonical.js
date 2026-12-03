'use strict';
/**
 * Canonical HPKE binding for one operation, subject, server project, provider and connection.
 * The project field is mandatory in the v2 contract; v1 remains available only for migration
 * fixtures and must not be used by production callables.
 */
const SAFE = /^[A-Za-z0-9_.:@-]{1,128}$/;

function sealInfo({ version = 2, kind, uid, projectId, serverProjectId, provider, connectionId, operationId, fingerprint }) {
  const tenantProjectId = serverProjectId ?? projectId;
  const fields = version === 1
    ? [kind, uid, provider, connectionId, operationId, fingerprint]
    : [kind, uid, tenantProjectId, provider, connectionId, operationId, fingerprint];
  for (const f of fields) {
    if (typeof f !== 'string' || !SAFE.test(f)) throw new Error('canonical_field_invalid');
  }
  return Buffer.from(`AIRI-BROKER-RESULT-v${version}|` + fields.map((f) => `${f.length}:${f}`).join('|'), 'utf8');
}

module.exports = { sealInfo };
