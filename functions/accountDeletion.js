'use strict';

// Audit 8.5: "delete account" must also remove the Firebase Auth user (and Storage files),
// otherwise the e-mail/identifier stays registered after the request reports "completed".
// Kept in its own module with injected dependencies so it can be tested without Firebase.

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

module.exports = { deleteAuthUser, deleteUserStorage };
