'use strict';

const { onCall, HttpsError } = require('firebase-functions/v2/https');
const { defineSecret } = require('firebase-functions/params');
const { getFirestore, FieldValue } = require('firebase-admin/firestore');

const POLLINATIONS_API_KEY = defineSecret('POLLINATIONS_API_KEY');
const MAX_DAILY_IMAGE_REQUESTS = 20;
const MAX_OUTPUT_BYTES = 25 * 1024 * 1024;
const ALLOWED_MIME_TYPES = new Set(['image/jpeg', 'image/png', 'image/webp']);

function utcDateKey(now = new Date()) {
  return now.toISOString().slice(0, 10);
}

function validateRequest(data) {
  const prompt = typeof data?.prompt === 'string' ? data.prompt.trim() : '';
  const width = Number(data?.width);
  const height = Number(data?.height);
  if (!prompt || prompt.length > 4_000) {
    throw new HttpsError('invalid-argument', 'Image prompt is invalid.');
  }
  if (!Number.isInteger(width) || width < 256 || width > 2048 ||
      !Number.isInteger(height) || height < 256 || height > 2048) {
    throw new HttpsError('invalid-argument', 'Image dimensions are invalid.');
  }
  return { prompt, width, height };
}

async function reserveQuota(uid, dateKey) {
  const db = getFirestore();
  const ref = db.doc(`users/${uid}/generationQuota/${dateKey}`);
  return db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    const used = Number(snap.exists ? snap.data().imageRequests : 0);
    if (!Number.isInteger(used) || used >= MAX_DAILY_IMAGE_REQUESTS) return false;
    tx.set(ref, {
      imageRequests: used + 1,
      limit: MAX_DAILY_IMAGE_REQUESTS,
      updatedAt: FieldValue.serverTimestamp(),
    }, { merge: true });
    return true;
  });
}

// Gives back a reserved request. Never goes below zero.
async function releaseQuota(uid, dateKey) {
  const db = getFirestore();
  const ref = db.doc(`users/${uid}/generationQuota/${dateKey}`);
  await db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    const used = Number(snap.exists ? snap.data().imageRequests : 0);
    if (!Number.isInteger(used) || used <= 0) return;
    tx.set(ref, { imageRequests: used - 1, updatedAt: FieldValue.serverTimestamp() }, { merge: true });
  });
}

// A failed generation is not charged, unless the provider rejected the request itself
// (keepCharge), so that a bad prompt cannot be retried without limit.
async function refundOnFailure(generate, release) {
  try {
    return await generate();
  } catch (error) {
    if (!error?.keepCharge) {
      try {
        await release();
      } catch (releaseError) {
        console.error('image_quota_refund_failed', { code: releaseError?.code || 'unknown' });
      }
    }
    throw error;
  }
}

function pollinationsUrl({ prompt, width, height }) {
  const encoded = encodeURIComponent(prompt);
  return `https://gen.pollinations.ai/image/${encoded}?model=black-forest-labs%2Fflux.1-schnell&width=${width}&height=${height}&nologo=true`;
}

async function fetchImage(request, apiKey) {
  const response = await fetch(pollinationsUrl(request), {
    headers: { Authorization: `Bearer ${apiKey}` },
    signal: AbortSignal.timeout(120_000),
  });
  if (response.status === 401 || response.status === 403) {
    throw new HttpsError('unauthenticated', 'Image provider authentication failed.');
  }
  if (response.status === 429) {
    throw new HttpsError('resource-exhausted', 'Image provider quota is exhausted.');
  }
  if (!response.ok) {
    const error = new HttpsError('failed-precondition', `Image provider returned HTTP ${response.status}.`);
    error.keepCharge = response.status >= 400 && response.status < 500 && response.status !== 408;
    throw error;
  }
  const mime = (response.headers.get('content-type') || '').split(';')[0].toLowerCase();
  if (!ALLOWED_MIME_TYPES.has(mime)) {
    throw new HttpsError('failed-precondition', 'Image provider returned an unsupported type.');
  }
  const buffer = Buffer.from(await response.arrayBuffer());
  if (buffer.length === 0 || buffer.length > MAX_OUTPUT_BYTES) {
    throw new HttpsError('resource-exhausted', 'Generated image exceeds the AIRI safety limit.');
  }
  return { mimeType: mime, bytesBase64: buffer.toString('base64') };
}

exports.generateImageArtifact = onCall({
  enforceAppCheck: true,
  cors: false,
  timeoutSeconds: 180,
  memory: '512MiB',
  secrets: [POLLINATIONS_API_KEY],
}, async (request) => {
  const uid = request.auth?.uid;
  if (!uid) throw new HttpsError('unauthenticated', 'Sign in before generating an image.');
  const input = validateRequest(request.data);
  const dateKey = utcDateKey();
  if (!await reserveQuota(uid, dateKey)) {
    throw new HttpsError('resource-exhausted', 'AIRI image quota is exhausted for today.');
  }
  try {
    return await refundOnFailure(
      () => fetchImage(input, POLLINATIONS_API_KEY.value()),
      () => releaseQuota(uid, dateKey),
    );
  } catch (error) {
    if (error instanceof HttpsError) throw error;
    if (error?.name === 'TimeoutError' || error?.name === 'AbortError') {
      throw new HttpsError('deadline-exceeded', 'Image generation timed out.');
    }
    console.error('image_generation_failed', { uid, code: error?.code || error?.name || 'unknown' });
    throw new HttpsError('internal', 'Image generation failed.');
  }
});

exports._test = { refundOnFailure, utcDateKey, validateRequest, pollinationsUrl, MAX_DAILY_IMAGE_REQUESTS };
