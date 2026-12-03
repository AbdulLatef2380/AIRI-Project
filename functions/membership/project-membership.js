'use strict';

const ID = /^[A-Za-z0-9_.:-]{1,128}$/;

/**
 * Single server-side membership source for broker authorization.
 * Client-supplied project identifiers are only lookup selectors; ownership/membership
 * is established exclusively by this Admin SDK read. Missing or malformed records deny.
 */
function createProjectMembershipRepository(db) {
  if (!db || typeof db.collection !== 'function') throw new Error('membership_database_required');
  return {
    async authorize({ uid, projectId, provider, connectionId, action }) {
      if (typeof uid !== 'string' || !uid || typeof projectId !== 'string' || !ID.test(projectId) ||
          typeof provider !== 'string' || !ID.test(provider) || typeof connectionId !== 'string' || !ID.test(connectionId) ||
          typeof action !== 'string' || !action) return null;
      try {
        const snap = await db.collection('projects').doc(projectId).collection('members').doc(uid).get();
        if (!snap.exists) return null;
        const member = snap.data() || {};
        if (member.state !== 'ACTIVE') return null;
        const role = typeof member.role === 'string' ? member.role : '';
        const allowed = Array.isArray(member.providers) ? member.providers : [];
        if (allowed.length && !allowed.includes(provider)) return null;
        if (action !== 'read' && !['OWNER', 'ADMIN', 'EDITOR'].includes(role)) return null;
        return { projectId, uid, role, provider, connectionId };
      } catch (_) {
        return null;
      }
    },
  };
}

module.exports = { createProjectMembershipRepository };
