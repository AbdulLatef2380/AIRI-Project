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
