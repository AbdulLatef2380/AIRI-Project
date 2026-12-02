'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { PROVIDERS } = require('../broker/providers');
const {
  blockedRequestedProviders,
  isProviderReleaseEnabled,
  parseRequestedProviderIds,
  selectEnabledProviders,
} = require('../broker/release-policy');

test('current release evidence keeps all legacy providers blocked, including docs-verified Box', () => {
  const ids = Object.keys(PROVIDERS);
  assert.equal(ids.length, 9);
  assert.deepEqual(selectEnabledProviders(PROVIDERS, ids), []);
  assert.deepEqual(blockedRequestedProviders(PROVIDERS, ids), ids);
  assert.equal(PROVIDERS.box.evidenceStatus, 'DOCS_VERIFIED');
  assert.equal(PROVIDERS.box.docsChecked, true);
  assert.equal(PROVIDERS.box.enabledInRelease, false);
});

test('requested provider IDs are validated, trimmed and deduplicated', () => {
  assert.deepEqual(parseRequestedProviderIds(' box,asana,box, ../bad, ,trello '), ['box', 'asana', 'trello']);
  assert.deepEqual(parseRequestedProviderIds(undefined), []);
});

test('release activation requires every evidence and release bit', () => {
  const verified = {
    docsChecked: true,
    evidenceStatus: 'DEVICE_VERIFIED',
    releaseStatus: 'READY',
    enabledInRelease: true,
  };
  assert.equal(isProviderReleaseEnabled(verified), true);
  for (const override of [
    { docsChecked: false },
    { evidenceStatus: 'DOCS_VERIFIED' },
    { releaseStatus: 'BLOCKED' },
    { enabledInRelease: false },
  ]) assert.equal(isProviderReleaseEnabled({ ...verified, ...override }), false);
});

test('only explicitly verified requested providers are selected', () => {
  const enabled = { docsChecked: true, evidenceStatus: 'ENABLED', releaseStatus: 'READY', enabledInRelease: true };
  const providers = { box: PROVIDERS.box, asana: enabled };
  assert.deepEqual(selectEnabledProviders(providers, ['box', 'asana', 'unknown']), ['asana']);
  assert.deepEqual(blockedRequestedProviders(providers, ['box', 'asana', 'unknown']), ['box', 'unknown']);
});
