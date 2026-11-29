'use strict';
/**
 * HPKE (RFC 9180) base mode: DHKEM(X25519, HKDF-SHA256) + HKDF-SHA256 + ChaCha20-Poly1305,
 * built only on Node's crypto primitives (no custom cipher). X25519 alone is a key agreement,
 * not encryption: the sealed result is HPKE-encrypted to the device's one-time public key and
 * bound, through the HPKE `info` string, to the operation, user and provider.
 *
 * Wire format of a sealed box: enc (32 bytes) || ciphertext+tag. This is the layout of a Tink
 * HPKE (NO_PREFIX) ciphertext, which is what the Android side opens. Interop with Tink is NOT yet
 * verified (see docs/P3_BROKER_STATUS.md); the primitives here are checked against RFC 7748 and
 * RFC 5869 vectors in test/hpke.test.js.
 */
const crypto = require('node:crypto');

const KEM_ID = 0x0020;
const KDF_ID = 0x0001;
const AEAD_ID = 0x0003;
const N_SECRET = 32;
const N_K = 32;
const N_N = 12;
const N_ENC = 32;
const TAG_LEN = 16;

const i2osp = (n, len) => {
  const b = Buffer.alloc(len);
  b.writeUIntBE(n, 0, len);
  return b;
};
const KEM_SUITE = Buffer.concat([Buffer.from('KEM'), i2osp(KEM_ID, 2)]);
const HPKE_SUITE = Buffer.concat([Buffer.from('HPKE'), i2osp(KEM_ID, 2), i2osp(KDF_ID, 2), i2osp(AEAD_ID, 2)]);

const hmac = (key, data) => crypto.createHmac('sha256', key).update(data).digest();

function hkdfExtract(salt, ikm) {
  return hmac(salt.length ? salt : Buffer.alloc(32), ikm);
}
function hkdfExpand(prk, info, length) {
  const out = [];
  let prev = Buffer.alloc(0);
  for (let i = 1; Buffer.concat(out).length < length; i++) {
    prev = hmac(prk, Buffer.concat([prev, info, Buffer.from([i])]));
    out.push(prev);
  }
  return Buffer.concat(out).subarray(0, length);
}
const labeledExtract = (suite, salt, label, ikm) =>
  hkdfExtract(salt, Buffer.concat([Buffer.from('HPKE-v1'), suite, Buffer.from(label), ikm]));
const labeledExpand = (suite, prk, label, info, length) =>
  hkdfExpand(prk, Buffer.concat([i2osp(length, 2), Buffer.from('HPKE-v1'), suite, Buffer.from(label), info]), length);

const SPKI_PREFIX = Buffer.from('302a300506032b656e032100', 'hex');
const PKCS8_PREFIX = Buffer.from('302e020100300506032b656e04220420', 'hex');

const publicKeyObject = (raw) => crypto.createPublicKey({ key: Buffer.concat([SPKI_PREFIX, raw]), format: 'der', type: 'spki' });
const privateKeyObject = (raw) => crypto.createPrivateKey({ key: Buffer.concat([PKCS8_PREFIX, raw]), format: 'der', type: 'pkcs8' });

function generateKeyPair() {
  const { publicKey, privateKey } = crypto.generateKeyPairSync('x25519');
  return {
    publicKey: publicKey.export({ type: 'spki', format: 'der' }).subarray(-32),
    privateKey: privateKey.export({ type: 'pkcs8', format: 'der' }).subarray(-32),
  };
}

function dh(privateRaw, publicRaw) {
  let secret;
  try {
    secret = crypto.diffieHellman({ privateKey: privateKeyObject(privateRaw), publicKey: publicKeyObject(publicRaw) });
  } catch (_) {
    // OpenSSL itself refuses low-order points; normalise so callers see one stable error.
    throw new Error('hpke_invalid_public_key');
  }
  // RFC 7748 §6.1 / RFC 9180 §7.1.4: reject the all-zero shared secret (low-order point).
  if (secret.every((byte) => byte === 0)) throw new Error('hpke_invalid_public_key');
  return secret;
}

function extractAndExpand(dhSecret, kemContext) {
  const prk = labeledExtract(KEM_SUITE, Buffer.alloc(0), 'eae_prk', dhSecret);
  return labeledExpand(KEM_SUITE, prk, 'shared_secret', kemContext, N_SECRET);
}

function keySchedule(sharedSecret, info) {
  const pskIdHash = labeledExtract(HPKE_SUITE, Buffer.alloc(0), 'psk_id_hash', Buffer.alloc(0));
  const infoHash = labeledExtract(HPKE_SUITE, Buffer.alloc(0), 'info_hash', info);
  const context = Buffer.concat([Buffer.from([0x00]), pskIdHash, infoHash]);
  const secret = labeledExtract(HPKE_SUITE, sharedSecret, 'secret', Buffer.alloc(0));
  return {
    key: labeledExpand(HPKE_SUITE, secret, 'key', context, N_K),
    baseNonce: labeledExpand(HPKE_SUITE, secret, 'base_nonce', context, N_N),
  };
}

const toBuffer = (v) => (Buffer.isBuffer(v) ? v : Buffer.from(v));

/** Single-shot seal. [ephemeral] is injectable for deterministic tests only. */
function seal(recipientPublicRaw, info, plaintext, aad = Buffer.alloc(0), ephemeral = null) {
  const pkR = toBuffer(recipientPublicRaw);
  if (pkR.length !== N_ENC) throw new Error('hpke_invalid_public_key');
  const eph = ephemeral || generateKeyPair();
  const enc = eph.publicKey;
  const shared = extractAndExpand(dh(eph.privateKey, pkR), Buffer.concat([enc, pkR]));
  const { key, baseNonce } = keySchedule(shared, toBuffer(info));
  const cipher = crypto.createCipheriv('chacha20-poly1305', key, baseNonce, { authTagLength: TAG_LEN });
  cipher.setAAD(toBuffer(aad), { plaintextLength: toBuffer(plaintext).length });
  const ct = Buffer.concat([cipher.update(toBuffer(plaintext)), cipher.final()]);
  return Buffer.concat([enc, ct, cipher.getAuthTag()]);
}

/** Single-shot open; throws on any authentication failure. Used by tests and a future desktop client. */
function open(recipientPrivateRaw, recipientPublicRaw, info, sealed, aad = Buffer.alloc(0)) {
  const box = toBuffer(sealed);
  if (box.length < N_ENC + TAG_LEN) throw new Error('hpke_malformed');
  const enc = box.subarray(0, N_ENC);
  const body = box.subarray(N_ENC, box.length - TAG_LEN);
  const tag = box.subarray(box.length - TAG_LEN);
  const shared = extractAndExpand(dh(toBuffer(recipientPrivateRaw), enc), Buffer.concat([enc, toBuffer(recipientPublicRaw)]));
  const { key, baseNonce } = keySchedule(shared, toBuffer(info));
  const decipher = crypto.createDecipheriv('chacha20-poly1305', key, baseNonce, { authTagLength: TAG_LEN });
  decipher.setAAD(toBuffer(aad), { plaintextLength: body.length });
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(body), decipher.final()]);
}

module.exports = { seal, open, generateKeyPair, dh, hkdfExtract, hkdfExpand, SUITE: 'HPKE-Base-X25519-HKDF-SHA256-ChaCha20Poly1305', N_ENC };
