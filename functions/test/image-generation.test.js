'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { _test } = require('../image-generation');

function valid(overrides = {}) {
  return { prompt: 'a clean AIRI logo', width: 1024, height: 1024, ...overrides };
}

test('image mediator validates bounded dimensions and prompt length', () => {
  assert.deepEqual(_test.validateRequest(valid()), valid());
  assert.throws(() => _test.validateRequest(valid({ width: 128 })), /dimensions/);
  assert.throws(() => _test.validateRequest(valid({ height: 4096 })), /dimensions/);
  assert.throws(() => _test.validateRequest(valid({ prompt: 'x'.repeat(4001) })), /prompt/);
});

test('image mediator uses the documented Flux model and never embeds a client key', () => {
  const url = _test.pollinationsUrl(valid());
  assert.match(url, /model=black-forest-labs%2Fflux\.1-schnell/);
  assert.match(url, /width=1024/);
  assert.match(url, /height=1024/);
  assert.equal(url.includes('POLLINATIONS_API_KEY'), false);
});

test('image quota is a bounded per-day policy', () => {
  assert.equal(_test.MAX_DAILY_IMAGE_REQUESTS, 20);
  assert.match(_test.utcDateKey(new Date('2026-12-07T23:59:59Z')), /^2026-12-07$/);
  assert.match(_test.utcDateKey(new Date('2026-12-08T00:00:00Z')), /^2026-12-08$/);
});

test('a failed generation is refunded once and keeps the original error', async () => {
  let refunds = 0;
  const release = async () => { refunds += 1; };
  assert.equal(await _test.refundOnFailure(async () => 'image', release), 'image');
  assert.equal(refunds, 0);
  const outage = new Error('provider down');
  await assert.rejects(_test.refundOnFailure(async () => { throw outage; }, release), outage);
  assert.equal(refunds, 1);
  await assert.rejects(_test.refundOnFailure(async () => { throw outage; }, async () => { throw new Error('db'); }), outage);
});

test('a request the provider rejects stays charged', async () => {
  let refunds = 0;
  const rejected = Object.assign(new Error('bad prompt'), { keepCharge: true });
  await assert.rejects(_test.refundOnFailure(async () => { throw rejected; }, async () => { refunds += 1; }), rejected);
  assert.equal(refunds, 0);
});
