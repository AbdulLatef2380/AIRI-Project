'use strict';

const ALLOWED_EVENTS = new Set([
  'reauth_required', 'health_failure', 'provider_latency', 'rate_limited',
  'vault_write', 'firestore_cost', 'backpressure_rejected', 'quota_rejected',
]);
const LABEL = /^[a-zA-Z][a-zA-Z0-9_.-]{0,31}$/;
const VALUE = /^[a-zA-Z0-9_.:-]{1,96}$/;
const SENSITIVE_LABEL = /(token|secret|password|credential|authorization|cookie|privatekey)/i;

function safeLabels(labels = {}) {
  if (!labels || typeof labels !== 'object' || Array.isArray(labels)) return {};
  return Object.fromEntries(Object.entries(labels)
    .filter(([key, value]) => LABEL.test(key) && !SENSITIVE_LABEL.test(key) && (typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean'))
    .map(([key, value]) => [key, String(value).slice(0, 96)])
    .filter(([, value]) => VALUE.test(value)));
}

function createOperationalMetrics({ sink = () => {}, clock = () => Date.now() } = {}) {
  const emit = (event, labels = {}, value = 1) => {
    if (!ALLOWED_EVENTS.has(event)) return false;
    const sample = { event, labels: safeLabels(labels), value: Number.isFinite(value) ? value : 1, at: clock() };
    try { sink(sample); } catch (_) { /* observability must never break broker execution */ }
    return true;
  };
  return Object.freeze({
    emit,
    reauth: (labels) => emit('reauth_required', labels),
    healthFailure: (labels) => emit('health_failure', labels),
    latency: (labels, milliseconds) => emit('provider_latency', labels, Math.max(0, Math.round(milliseconds))),
    rateLimited: (labels) => emit('rate_limited', labels),
    vaultWrite: (labels) => emit('vault_write', labels),
    firestoreCost: (labels, reads) => emit('firestore_cost', labels, reads),
    backpressure: (labels) => emit('backpressure_rejected', labels),
    quota: (labels) => emit('quota_rejected', labels),
  });
}

module.exports = { ALLOWED_EVENTS, createOperationalMetrics, safeLabels };
