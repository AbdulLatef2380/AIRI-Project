'use strict';
/**
 * Canonical HPKE `info` binding a sealed result to ONE operation, user, provider and connection.
 * Length-prefixed fields: no delimiter ambiguity. MUST stay byte-identical to the Android
 * implementation (BrokerCanonical.kt); both tests pin the same expected string.
 */
const SAFE = /^[A-Za-z0-9_.:@-]{1,128}$/;

function sealInfo({ kind, uid, provider, connectionId, operationId, fingerprint }) {
  const fields = [kind, uid, provider, connectionId, operationId, fingerprint];
  for (const f of fields) {
    if (typeof f !== 'string' || !SAFE.test(f)) throw new Error('canonical_field_invalid');
  }
  return Buffer.from('AIRI-BROKER-RESULT-v1|' + fields.map((f) => `${f.length}:${f}`).join('|'), 'utf8');
}

module.exports = { sealInfo };
