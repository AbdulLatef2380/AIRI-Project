'use strict';

const DEFAULTS = Object.freeze({
  connection: 20,
  subjectPerMinute: 60,
  projectPerMinute: 600,
  providerPerMinute: 300,
  concurrent: 8,
});
const positive = (n) => Number.isInteger(n) && n > 0;

function validateLimits(limits = {}) {
  const merged = { ...DEFAULTS, ...limits };
  const invalid = Object.entries(merged).filter(([, value]) => !positive(value)).map(([key]) => key);
  return { ok: invalid.length === 0, invalid, limits: merged };
}

function createQuotaPolicy({ limits = {}, clock = () => Date.now() } = {}) {
  const checked = validateLimits(limits);
  if (!checked.ok) throw new TypeError(`invalid quota limits: ${checked.invalid.join(',')}`);
  const windows = new Map();
  const active = new Map();
  const key = (kind, value) => `${kind}:${String(value || 'unknown').slice(0, 128)}`;
  const allowWindow = (bucket, max, now) => {
    const existing = windows.get(bucket);
    if (!existing || now - existing.startedAt >= 60000) {
      windows.set(bucket, { startedAt: now, count: 1 });
      return true;
    }
    if (existing.count >= max) return false;
    existing.count += 1;
    return true;
  };
  const acquire = ({ subjectId, projectId, providerId, connectionId } = {}) => {
    const now = clock();
    const checks = [
      ['subject', key('subject', subjectId), checked.limits.subjectPerMinute],
      ['project', key('project', projectId), checked.limits.projectPerMinute],
      ['provider', key('provider', providerId), checked.limits.providerPerMinute],
    ];
    const failed = checks.find(([, bucket, max]) => !allowWindow(bucket, max, now));
    if (failed) return { ok: false, code: 'rate_limit_exceeded', dimension: failed[0], retryAfterMs: 60000 - (now - windows.get(failed[1]).startedAt) };
    const connectionKey = key('connection', connectionId);
    const count = active.get(connectionKey) || 0;
    if (count >= checked.limits.concurrent) return { ok: false, code: 'backpressure', dimension: 'concurrent', retryAfterMs: 1000 };
    active.set(connectionKey, count + 1);
    return { ok: true, release: () => { const current = active.get(connectionKey) || 1; if (current <= 1) active.delete(connectionKey); else active.set(connectionKey, current - 1); } };
  };
  return Object.freeze({ limits: checked.limits, acquire });
}

module.exports = { DEFAULTS, createQuotaPolicy, validateLimits };
