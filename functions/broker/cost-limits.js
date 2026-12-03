'use strict';

const LIMITS = Object.freeze({ maxCallablePayloadBytes: 10 * 1024 * 1024, maxFirestoreBatchWrites: 500, maxFirestoreDocumentBytes: 1024 * 1024, maxFunctionTimeoutSeconds: 540, maxFunctionMemoryMb: 32768 });
function validateCostPlan(plan = {}) {
  const errors = [];
  if (!Number.isInteger(plan.callablePayloadBytes) || plan.callablePayloadBytes <= 0 || plan.callablePayloadBytes > LIMITS.maxCallablePayloadBytes) errors.push('callablePayloadBytes');
  if (!Number.isInteger(plan.firestoreBatchWrites) || plan.firestoreBatchWrites <= 0 || plan.firestoreBatchWrites > LIMITS.maxFirestoreBatchWrites) errors.push('firestoreBatchWrites');
  if (!Number.isInteger(plan.firestoreDocumentBytes) || plan.firestoreDocumentBytes <= 0 || plan.firestoreDocumentBytes > LIMITS.maxFirestoreDocumentBytes) errors.push('firestoreDocumentBytes');
  if (!Number.isInteger(plan.functionTimeoutSeconds) || plan.functionTimeoutSeconds <= 0 || plan.functionTimeoutSeconds > LIMITS.maxFunctionTimeoutSeconds) errors.push('functionTimeoutSeconds');
  if (!Number.isInteger(plan.functionMemoryMb) || plan.functionMemoryMb <= 0 || plan.functionMemoryMb > LIMITS.maxFunctionMemoryMb) errors.push('functionMemoryMb');
  return { ok: errors.length === 0, errors, limits: LIMITS, deploymentEvidence: 'NOT_RUN' };
}
module.exports = { LIMITS, validateCostPlan };
