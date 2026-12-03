'use strict';

const ID = /^[A-Za-z0-9_.:-]{1,128}$/;
const PERMISSIONS = new Set(['read', 'write', 'delete']);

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
        const projectRef = db.collection('projects').doc(projectId);
        const [projectSnap, memberSnap] = await Promise.all([
          projectRef.get(),
          projectRef.collection('members').doc(uid).get(),
        ]);
        if (!projectSnap.exists || !memberSnap.exists) return null;
        const project = projectSnap.data() || {};
        if (project.state !== 'ACTIVE') return null;
        const member = memberSnap.data() || {};
        if (member.state !== 'ACTIVE') return null;
        if (member.uid !== uid) return null;
        const role = typeof member.role === 'string' ? member.role : '';
        if (!['OWNER', 'ADMIN', 'EDITOR', 'VIEWER'].includes(role)) return null;
        const permissions = member.permissions === undefined
          ? ['read', ...(['OWNER', 'ADMIN', 'EDITOR'].includes(role) ? ['write'] : [])]
          : member.permissions;
        if (!Array.isArray(permissions) || permissions.some((permission) => typeof permission !== 'string' || !PERMISSIONS.has(permission))) return null;
        if (!permissions.includes(action)) return null;
        if (member.providers !== undefined &&
            (!Array.isArray(member.providers) || member.providers.some((item) => typeof item !== 'string' || !ID.test(item)))) return null;
        const allowed = Array.isArray(member.providers) ? member.providers : [];
        if (allowed.length && provider !== 'list' && !allowed.includes(provider)) return null;
        return { serverProjectId: projectId, projectId, uid, role, provider, connectionId };
      } catch (_) {
        return null;
      }
    },
  };
}

module.exports = { createProjectMembershipRepository };
