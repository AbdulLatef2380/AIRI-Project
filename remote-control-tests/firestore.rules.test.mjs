import fs from 'node:fs';
import { initializeTestEnvironment, assertFails, assertSucceeds } from '@firebase/rules-unit-testing';
import { doc, setDoc, updateDoc, deleteDoc, getDoc, getDocs, collection, query, where, Timestamp, serverTimestamp } from 'firebase/firestore';

const rules = fs.readFileSync(new URL('../firestore.rules', import.meta.url), 'utf8');
const projectId = 'demo-airi-remote-control';
const now = Date.now();
const activeSession = {
  ownerId: 'alice',
  desktopDeviceId: 'desktop-1',
  revoked: false,
  expiresAt: Timestamp.fromMillis(now + 5 * 60_000)
};

const validDevice = (deviceId, platform, status = 'PENDING') => ({
  deviceId,
  ownerId: 'alice',
  displayName: platform === 'DESKTOP' ? 'AIRI Desktop' : 'AIRI Android',
  platform,
  createdAt: serverTimestamp(),
  lastSeenAt: serverTimestamp(),
  status,
  capabilities: ['REQUEST_STATUS', 'SYNC_STATE']
});

const validCommand = (overrides = {}) => ({
  commandId: 'command-1',
  ownerId: 'alice',
  desktopDeviceId: 'desktop-1',
  controllerDeviceId: 'android-1',
  sessionId: 'session-1',
  commandType: 'REQUEST_STATUS',
  payload: {},
  sequence: 1,
  createdAt: serverTimestamp(),
  expiresAt: Timestamp.fromMillis(now + 5 * 60_000),
  correlationId: 'correlation-1',
  ...overrides
});

const environment = await initializeTestEnvironment({ projectId, firestore: { rules } });

async function verify(name, assertion) {
  await assertion;
  console.log(`verified: ${name}`);
}

async function seed() {
  await environment.clearFirestore();
  await environment.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await setDoc(doc(db, 'users/alice/devices/desktop-1'), {
      ...validDevice('desktop-1', 'DESKTOP', 'PAIRED'),
      createdAt: Timestamp.fromMillis(now),
      lastSeenAt: Timestamp.fromMillis(now)
    });
    await setDoc(doc(db, 'users/alice/devices/android-1'), {
      ...validDevice('android-1', 'ANDROID', 'PAIRED'),
      createdAt: Timestamp.fromMillis(now),
      lastSeenAt: Timestamp.fromMillis(now)
    });
    await setDoc(doc(db, 'users/alice/devices/desktop-1/sessions/session-1'), activeSession);
    await setDoc(doc(context.firestore(), 'projects/project-alice'), { ownerId: 'alice', name: 'Alice private project' });
    await setDoc(doc(context.firestore(), 'projects/project-alice/members/alice'), { uid: 'alice', role: 'owner', permissions: ['admin'] });
    await setDoc(doc(context.firestore(), 'projects/project-bob'), { ownerId: 'bob', name: 'Bob private project' });
    await setDoc(doc(context.firestore(), 'projects/project-bob/members/bob'), { uid: 'bob', role: 'owner', permissions: ['admin'] });
  });
}

try {
  await seed();
  const alice = environment.authenticatedContext('alice').firestore();
  const bob = environment.authenticatedContext('bob').firestore();
  const anonymous = environment.unauthenticatedContext().firestore();

  await verify('unauthenticated device creation is denied', assertFails(setDoc(doc(anonymous, 'users/alice/devices/desktop-2'), validDevice('desktop-2', 'DESKTOP'))));
  await verify('owner Android pending-device creation is allowed', assertSucceeds(setDoc(doc(alice, 'users/alice/devices/android-2'), validDevice('android-2', 'ANDROID'))));
  await verify('owner desktop-device creation is denied', assertFails(setDoc(doc(alice, 'users/alice/devices/desktop-2'), validDevice('desktop-2', 'DESKTOP', 'PENDING'))));
  await verify('owner paired-device creation is denied', assertFails(setDoc(doc(alice, 'users/alice/devices/android-3'), validDevice('android-3', 'ANDROID', 'PAIRED'))));
  await verify('other user device creation is denied', assertFails(setDoc(doc(bob, 'users/alice/devices/desktop-3'), validDevice('desktop-3', 'DESKTOP'))));

  const marker = 'users/alice/sync_meta/operations/entries/' + 'a'.repeat(64);
  const markerData = { operationId: 'profile:alice:1', kind: 'profile', committedAtMs: now };
  await verify('owner reads a missing sync marker', assertSucceeds(getDoc(doc(alice, marker))));
  await verify('owner writes a sync marker', assertSucceeds(setDoc(doc(alice, marker), markerData)));
  await verify('other user cannot read a sync marker', assertFails(getDoc(doc(bob, marker))));
  await verify('sync marker with extra fields is denied', assertFails(setDoc(doc(alice, marker), { ...markerData, extra: 1 })));

  await verify('active-session allowlisted command is allowed', assertSucceeds(setDoc(doc(alice, 'users/alice/devices/desktop-1/commands/command-1'), validCommand())));
  await verify('unknown command is denied', assertFails(setDoc(doc(alice, 'users/alice/devices/desktop-1/commands/command-2'), validCommand({ commandId: 'command-2', commandType: 'UNKNOWN' }))));
  await verify('oversized text payload is denied', assertFails(setDoc(doc(alice, 'users/alice/devices/desktop-1/commands/command-3'), validCommand({ commandId: 'command-3', commandType: 'SUBMIT_TEXT_REQUEST', payload: { text: 'x'.repeat(8_001) } }))));
  await verify('command update is denied', assertFails(updateDoc(doc(alice, 'users/alice/devices/desktop-1/commands/command-1'), { sequence: 2 })));
  await verify('command deletion is denied', assertFails(deleteDoc(doc(alice, 'users/alice/devices/desktop-1/commands/command-1'))));

  await environment.withSecurityRulesDisabled(async (context) => {
    await setDoc(doc(context.firestore(), 'users/alice/devices/desktop-1/sessions/expired-session'), {
      ...activeSession,
      expiresAt: Timestamp.fromMillis(now - 1)
    });
  });
  await verify('expired session command is denied', assertFails(setDoc(doc(alice, 'users/alice/devices/desktop-1/commands/command-4'), validCommand({ commandId: 'command-4', sessionId: 'expired-session' }))));
  await verify('pending controller command is denied', assertFails(setDoc(doc(alice, 'users/alice/devices/desktop-1/commands/command-5'), validCommand({ commandId: 'command-5', controllerDeviceId: 'android-2' }))));

  await verify('project owner cannot read project document', assertFails(getDoc(doc(alice, 'projects/project-alice'))));
  await verify('non-owner cannot read project document', assertFails(getDoc(doc(bob, 'projects/project-alice'))));
  await verify('anonymous cannot read project document', assertFails(getDoc(doc(anonymous, 'projects/project-alice'))));
  await verify('project cannot be created by client', assertFails(setDoc(doc(alice, 'projects/project-new'), { ownerId: 'alice' })));
  await verify('project cannot be updated by client', assertFails(updateDoc(doc(alice, 'projects/project-alice'), { name: 'Changed' })));
  await verify('project cannot be deleted by client', assertFails(deleteDoc(doc(alice, 'projects/project-alice'))));
  await verify('member cannot read membership document', assertFails(getDoc(doc(alice, 'projects/project-alice/members/alice'))));
  await verify('non-member cannot read membership document', assertFails(getDoc(doc(bob, 'projects/project-alice/members/alice'))));
  await verify('owner membership cannot be created by client', assertFails(setDoc(doc(alice, 'projects/project-new/members/alice'), { uid: 'alice', role: 'owner' })));
  await verify('membership cannot be created by client', assertFails(setDoc(doc(alice, 'projects/project-alice/members/carol'), { uid: 'carol', role: 'member' })));
  await verify('membership role cannot be promoted', assertFails(updateDoc(doc(alice, 'projects/project-alice/members/alice'), { role: 'owner' })));
  await verify('membership permissions cannot be escalated', assertFails(updateDoc(doc(alice, 'projects/project-alice/members/alice'), { permissions: ['admin', 'manage_members'] })));
  await verify('membership cannot be deleted by client', assertFails(deleteDoc(doc(alice, 'projects/project-alice/members/alice'))));
  await verify('collection query cannot enumerate projects', assertFails(getDocs(collection(alice, 'projects'))));
  await verify('filtered collection query cannot leak projects', assertFails(getDocs(query(collection(alice, 'projects'), where('ownerId', '==', 'alice')))));
  await verify('membership collection query cannot enumerate memberships', assertFails(getDocs(query(collection(alice, 'projects/project-alice/members')))));
  await verify('filtered membership query cannot leak memberships', assertFails(getDocs(query(collection(alice, 'projects/project-alice/members'), where('uid', '==', 'alice')))));

  console.log('Firestore remote-control rules tests passed.');
} finally {
  await environment.cleanup();
}
