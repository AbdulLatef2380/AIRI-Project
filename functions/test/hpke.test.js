'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const hpke = require('../broker/hpke');
const { sealInfo } = require('../broker/canonical');

const hex = (s) => Buffer.from(s, 'hex');

test('X25519 wrapper matches RFC 7748 section 6.1 vector', () => {
  const alicePriv = hex('77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a');
  const bobPub = hex('de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f');
  assert.equal(hpke.dh(alicePriv, bobPub).toString('hex'), '4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742');
});

test('HKDF extract/expand match RFC 5869 test case 1', () => {
  const ikm = Buffer.alloc(22, 0x0b);
  const salt = hex('000102030405060708090a0b0c');
  const info = hex('f0f1f2f3f4f5f6f7f8f9');
  const prk = hpke.hkdfExtract(salt, ikm);
  assert.equal(prk.toString('hex'), '077709362c2e32df0ddc3f0dc47bba6390b6c73bb50f9c3122ec844ad7c2b3e5');
  assert.equal(hpke.hkdfExpand(prk, info, 42).toString('hex'),
    '3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865');
});

const INFO = sealInfo({ kind: 'refresh', uid: 'u1', serverProjectId: 'server-project-1', provider: 'box', connectionId: 'box', operationId: '123e4567-e89b-42d3-a456-426614174000', fingerprint: 'ab12' });

test('seal/open round trip; ciphertext is not the plaintext', () => {
  const dev = hpke.generateKeyPair();
  const pt = Buffer.from('{"access_token":"SECRET-ACCESS"}');
  const box = hpke.seal(dev.publicKey, INFO, pt);
  assert.equal(box.includes(Buffer.from('SECRET-ACCESS')), false);
  assert.deepEqual(hpke.open(dev.privateKey, dev.publicKey, INFO, box), pt);
});

test('each seal uses a fresh ephemeral key (different output for same input)', () => {
  const dev = hpke.generateKeyPair();
  const a = hpke.seal(dev.publicKey, INFO, 'x');
  const b = hpke.seal(dev.publicKey, INFO, 'x');
  assert.notDeepEqual(a, b);
});

test('binding: wrong info, wrong key, tampered bytes and truncation all fail to open', () => {
  const dev = hpke.generateKeyPair();
  const other = hpke.generateKeyPair();
  const box = hpke.seal(dev.publicKey, INFO, 'payload');
  const otherInfo = sealInfo({ kind: 'refresh', uid: 'u2', serverProjectId: 'server-project-1', provider: 'box', connectionId: 'box', operationId: '123e4567-e89b-42d3-a456-426614174000', fingerprint: 'ab12' });
  assert.throws(() => hpke.open(dev.privateKey, dev.publicKey, otherInfo, box));
  assert.throws(() => hpke.open(other.privateKey, other.publicKey, INFO, box));
  for (const i of [0, 40, box.length - 1]) {
    const t = Buffer.from(box); t[i] ^= 1;
    assert.throws(() => hpke.open(dev.privateKey, dev.publicKey, INFO, t), `tamper at ${i}`);
  }
  assert.throws(() => hpke.open(dev.privateKey, dev.publicKey, INFO, box.subarray(0, 30)));
});

test('binding: every identity/context field and a replayed operation context fail to open', () => {
  const dev = hpke.generateKeyPair();
  const fields = {
    kind: 'refresh', uid: 'u1', serverProjectId: 'server-project-1',
    provider: 'box', connectionId: 'box',
    operationId: '123e4567-e89b-42d3-a456-426614174000', fingerprint: 'ab12',
  };
  const info = sealInfo(fields);
  const box = hpke.seal(dev.publicKey, info, 'bound payload');
  for (const field of Object.keys(fields)) {
    const altered = { ...fields, [field]: `${fields[field]}-changed` };
    assert.throws(
      () => hpke.open(dev.privateKey, dev.publicKey, sealInfo(altered), box),
      `must reject changed ${field}`,
    );
  }
  // This crypto layer is stateless: replay rejection depends on binding the unique operationId.
  const replayed = { ...fields, operationId: '223e4567-e89b-42d3-a456-426614174000' };
  assert.throws(() => hpke.open(dev.privateKey, dev.publicKey, sealInfo(replayed), box), 'must reject ciphertext in another operation context');
});

test('rejects malformed and low-order recipient keys', () => {
  assert.throws(() => hpke.seal(Buffer.alloc(31), INFO, 'x'), /hpke_invalid_public_key/);
  assert.throws(() => hpke.seal(Buffer.alloc(32), INFO, 'x'), /hpke_invalid_public_key/); // all-zero point
});

test('canonical info is pinned (same string is asserted in BrokerCanonicalTest.kt) and rejects delimiters', () => {
  assert.equal(INFO.toString('utf8'),
    'AIRI-BROKER-RESULT-v2|7:refresh|2:u1|16:server-project-1|3:box|3:box|36:123e4567-e89b-42d3-a456-426614174000|4:ab12');
  assert.throws(() => sealInfo({ kind: 'a|b', uid: 'u', projectId: 'p', provider: 'p', connectionId: 'c', operationId: 'o', fingerprint: 'f' }));
});
