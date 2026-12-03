'use strict';

const crypto = require('node:crypto');
const SECRET_KEY = /(token|secret|password|credential|authorization|cookie|privatekey|plaintext)/i;
const SAFE_KEYS = new Set(['connectionId', 'providerId', 'subjectUid', 'serverProjectId', 'tokenStorageMode', 'keyHash', 'createdAt', 'updatedAt', 'status', 'scopes', 'expiresAt', 'vaultReference']);

function canonical(value) {
  if (Array.isArray(value)) return value.map(canonical);
  if (value && typeof value === 'object') return Object.fromEntries(Object.keys(value).sort().map((k) => [k, canonical(value[k])]));
  return value;
}
function digest(value) { return crypto.createHash('sha256').update(JSON.stringify(canonical(value))).digest('hex'); }
function assertSafeRecord(record) {
  if (!record || typeof record !== 'object' || Array.isArray(record)) throw new TypeError('metadata record required');
  for (const [key, value] of Object.entries(record)) {
    if (SECRET_KEY.test(key) && key !== 'tokenStorageMode') throw new Error('plaintext_secret_field_rejected');
    if (!SAFE_KEYS.has(key)) throw new Error(`unsupported_recovery_field:${key}`);
    if (typeof value === 'string' && key !== 'vaultReference' && SECRET_KEY.test(value)) throw new Error('secret_like_value_rejected');
  }
  if (record.tokenStorageMode && !['SERVER_VAULT', 'DEVICE_HPKE'].includes(record.tokenStorageMode)) throw new Error('invalid_storage_mode');
  if (record.tokenStorageMode === 'SERVER_VAULT' && typeof record.vaultReference !== 'string') throw new Error('vault_reference_required');
  return true;
}
function exportMetadata(records, { tenantId, generatedAt = new Date().toISOString() } = {}) {
  if (typeof tenantId !== 'string' || tenantId.length < 1 || tenantId.length > 128) throw new TypeError('tenantId required');
  const items = (records || []).map((record) => { assertSafeRecord(record); if (record.serverProjectId && record.serverProjectId !== tenantId) throw new Error('tenant_mismatch'); return { ...record, serverProjectId: tenantId }; });
  const payload = { schemaVersion: 1, tenantId, generatedAt, records: items };
  return { ...payload, sha256: digest(payload) };
}
function restoreMetadata(bundle, { tenantId } = {}) {
  if (!bundle || bundle.schemaVersion !== 1 || bundle.tenantId !== tenantId || !Array.isArray(bundle.records)) throw new Error('invalid_recovery_bundle');
  const copy = { schemaVersion: bundle.schemaVersion, tenantId: bundle.tenantId, generatedAt: bundle.generatedAt, records: bundle.records };
  if (digest(copy) !== bundle.sha256) throw new Error('recovery_checksum_mismatch');
  copy.records.forEach((record) => { assertSafeRecord(record); if (record.serverProjectId !== tenantId) throw new Error('tenant_mismatch'); });
  return copy.records.map((record) => ({ ...record }));
}
module.exports = { assertSafeRecord, exportMetadata, restoreMetadata };
