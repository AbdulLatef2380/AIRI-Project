'use strict';

const ENABLED_EVIDENCE = new Set(['DEVICE_VERIFIED', 'ENABLED']);
const PROVIDER_ID = /^[a-z][a-z0-9_]{1,24}$/;

function isProviderReleaseEnabled(spec) {
  return Boolean(spec && spec.docsChecked === true && spec.releaseStatus === 'READY' &&
    spec.enabledInRelease === true && ENABLED_EVIDENCE.has(spec.evidenceStatus));
}

function parseRequestedProviderIds(value) {
  if (typeof value !== 'string' || value.length === 0) return [];
  return [...new Set(value.split(',').map((id) => id.trim()).filter((id) => PROVIDER_ID.test(id)))];
}

function selectEnabledProviders(providers, requestedIds) {
  if (!providers || typeof providers !== 'object' || Array.isArray(providers)) return [];
  return [...new Set(requestedIds || [])].filter((id) => Object.hasOwn(providers, id) && isProviderReleaseEnabled(providers[id]));
}

function blockedRequestedProviders(providers, requestedIds) {
  if (!providers || typeof providers !== 'object' || Array.isArray(providers)) return [...new Set(requestedIds || [])];
  return [...new Set(requestedIds || [])].filter((id) => !Object.hasOwn(providers, id) || !isProviderReleaseEnabled(providers[id]));
}

module.exports = {
  ENABLED_EVIDENCE,
  blockedRequestedProviders,
  isProviderReleaseEnabled,
  parseRequestedProviderIds,
  selectEnabledProviders,
};
