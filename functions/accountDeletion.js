'use strict';

// Account deletion helpers are dependency-injected so they can be tested without Firebase.

/** Delete the Auth user. A user that is already gone counts as success (idempotent retries). */
async function deleteAuthUser(auth, uid) {
  try {
    await auth.deleteUser(uid);
    return 'deleted';
  } catch (err) {
    if (err && err.code === 'auth/user-not-found') return 'absent';
    throw err;
  }
}

/** Best-effort removal of everything stored under users/{uid}/ in the default bucket. */
async function deleteUserStorage(bucket, uid) {
  if (!bucket) return 'skipped';
  try {
    await bucket.deleteFiles({ prefix: `users/${uid}/`, force: true });
    return 'deleted';
  } catch (err) {
    // No bucket configured / no files: not a reason to keep the account alive.
    if (err && (err.code === 404 || err.code === 'storage/object-not-found')) return 'absent';
    console.warn('Storage cleanup skipped', { code: err && err.code });
    return 'skipped';
  }
}

/**
 * Atomically claims the server-side fence. The fence survives account deletion,
 * and a retry is accepted only for the same idempotent deletion request.
 */
async function claimDeletionFence(db, uid, requestId) {
  const ref = db.doc(`accountDeletionFences/${uid}`);
  return db.runTransaction(async (tx) => {
    const existing = await tx.get(ref);
    if (existing.exists) return existing.data().requestId === requestId;
    tx.create(ref, {
      uid,
      requestId,
      status: 'IN_PROGRESS',
      startedAt: new Date(),
    });
    return true;
  });
}

module.exports = { deleteAuthUser, deleteUserStorage, claimDeletionFence };
