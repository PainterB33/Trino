import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';
import { after, before, beforeEach, describe, it } from 'node:test';
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
} from '@firebase/rules-unit-testing';
import {
  collection,
  deleteDoc,
  doc,
  getDoc,
  getDocs,
  setDoc,
  updateDoc,
} from 'firebase/firestore';

const PROJECT_ID = 'demo-trino';
const OWNER = 'user-owner-1';
const OTHER = 'user-other-2';

const LISTENING_ID = '3f6b2a10-1234-4abc-9def-0123456789ab';
const PAST = new Date('2026-01-01T00:00:00.000Z');
const FUTURE = new Date(Date.now() + 24 * 60 * 60 * 1000);

let testEnv;

function listeningRef(uid, id = LISTENING_ID) {
  return doc(testEnv.authenticatedContext(uid).firestore(), 'users', uid, 'listenings', id);
}

function discoveryRef(uid, speciesCode) {
  return doc(testEnv.authenticatedContext(uid).firestore(), 'users', uid, 'discoveries', speciesCode);
}

function unauthListeningRef(id = LISTENING_ID) {
  return doc(testEnv.unauthenticatedContext().firestore(), 'users', OWNER, 'listenings', id);
}

function validListening(overrides = {}) {
  return {
    id: LISTENING_ID,
    ownerId: OWNER,
    outcome: 'ACCEPTED',
    speciesCode: 'turdus',
    timestamp: PAST,
    confidence: 0.9,
    origin: 'MIC',
    inferenceMs: 12.5,
    modelVersion: 'model-v1',
    durationMs: 5000,
    deleted: false,
    updatedAt: PAST,
    syncState: 'pending',
    ...overrides,
  };
}

function validDiscovery(overrides = {}) {
  return {
    ownerId: OWNER,
    speciesCode: 'turdus',
    discoveredAt: PAST,
    listeningId: LISTENING_ID,
    updatedAt: PAST,
    syncState: 'pending',
    ...overrides,
  };
}

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules: readFileSync(new URL('../firestore.rules', import.meta.url), 'utf8'),
      host: '127.0.0.1',
      port: 8080,
    },
  });
});

after(async () => {
  await testEnv.cleanup();
});

beforeEach(async () => {
  await testEnv.clearFirestore();
});

describe('listenings', () => {
  it('allows the owner to create, read, update and delete', async () => {
    const ref = listeningRef(OWNER);
    await assertSucceeds(setDoc(ref, validListening()));
    await assertSucceeds(getDoc(ref));
    await assertSucceeds(
      updateDoc(ref, { deleted: true, updatedAt: new Date('2026-01-02T00:00:00.000Z') }),
    );
    await assertSucceeds(deleteDoc(ref));
  });

  it('allows optional lat/lon together', async () => {
    const ref = listeningRef(OWNER);
    await assertSucceeds(setDoc(ref, validListening({ lat: 4.71, lon: -74.07 })));
  });

  it('allows nullable outcome fields for non-accepted listenings', async () => {
    const ref = listeningRef(OWNER, 'uncertain-1');
    const payload = validListening({
      id: 'uncertain-1',
      outcome: 'UNCERTAIN',
      speciesCode: null,
      confidence: null,
    });
    delete payload.inferenceMs;
    await assertSucceeds(setDoc(ref, payload));
  });

  it('denies another authenticated user all operations', async () => {
    await assertSucceeds(setDoc(listeningRef(OWNER), validListening()));
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(getDoc(doc(other, 'users', OWNER, 'listenings', LISTENING_ID)));
    await assertFails(setDoc(doc(other, 'users', OWNER, 'listenings', 'other-id'), validListening()));
    await assertFails(deleteDoc(doc(other, 'users', OWNER, 'listenings', LISTENING_ID)));
    await assertFails(getDocs(collection(other, 'users', OWNER, 'listenings')));
  });

  it('denies unauthenticated access', async () => {
    await assertSucceeds(setDoc(listeningRef(OWNER), validListening()));
    await assertFails(getDoc(unauthListeningRef()));
    await assertFails(
      setDoc(unauthListeningRef('unauth-id'), validListening({ id: 'unauth-id' })),
    );
  });

  it('rejects payloads with fields outside the whitelist', async () => {
    await assertFails(
      setDoc(listeningRef(OWNER, 'extra-field'), validListening({ id: 'extra-field', audio: [0.1, 0.2] })),
    );
    const missingField = validListening({ id: 'missing-field' });
    delete missingField.ownerId;
    await assertFails(setDoc(listeningRef(OWNER, 'missing-field'), missingField));
  });

  it('rejects invalid field values', async () => {
    const cases = [
      { outcome: 'MAYBE' },
      { speciesCode: 'BAD!' },
      { speciesCode: 'ab' },
      { speciesCode: 'waytoolongcode' },
      { speciesCode: 'has_underscore' },
      { confidence: 1.5 },
      { confidence: -0.1 },
      { confidence: 'high' },
      { origin: 'RADIO' },
      { lat: 91 },
      { lon: -181 },
      { lat: 4.7 },
      { lat: null, lon: -74.07 },
      { lat: 4.71, lon: null },
      { inferenceMs: -1 },
      { inferenceMs: 'fast' },
      { durationMs: -5 },
      { durationMs: 1.5 },
      { deleted: 'yes' },
      { modelVersion: '' },
      { syncState: 'x'.repeat(33) },
      { timestamp: '2026-01-01' },
      { updatedAt: '2026-01-01' },
      { ownerId: OTHER },
      { id: 'different-id' },
    ];
    for (const [index, patch] of cases.entries()) {
      const id = `invalid-${index}`;
      await assertFails(
        setDoc(listeningRef(OWNER, id), validListening({ id, ...patch })),
        `expected rejection for ${JSON.stringify(patch)}`,
      );
    }
  });

  it('rejects an update that moves updatedAt backwards', async () => {
    const ref = listeningRef(OWNER);
    await assertSucceeds(setDoc(ref, validListening()));
    await assertFails(
      updateDoc(ref, { confidence: 0.5, updatedAt: new Date('2025-12-31T00:00:00.000Z') }),
    );
    await assertSucceeds(
      updateDoc(ref, { confidence: 0.5, updatedAt: new Date('2026-01-03T00:00:00.000Z') }),
    );
  });
});

describe('discoveries', () => {
  it('allows the owner to create, read and update', async () => {
    const ref = discoveryRef(OWNER, 'turdus');
    await assertSucceeds(setDoc(ref, validDiscovery()));
    await assertSucceeds(getDoc(ref));
    await assertSucceeds(
      updateDoc(ref, {
        listeningId: 'another-listening',
        syncState: 'synced',
      }),
    );
  });

  it('requires the document id to equal speciesCode', async () => {
    await assertFails(setDoc(discoveryRef(OWNER, 'turdus'), validDiscovery({ speciesCode: 'other1' })));
    await assertFails(setDoc(discoveryRef(OWNER, 'other1'), validDiscovery()));
  });

  it('rejects discoveredAt in the future', async () => {
    await assertFails(setDoc(discoveryRef(OWNER, 'turdus'), validDiscovery({ discoveredAt: FUTURE })));
  });

  it('requires updatedAt and rejects it moving backwards', async () => {
    const missing = validDiscovery();
    delete missing.updatedAt;
    await assertFails(setDoc(discoveryRef(OWNER, 'turdus'), missing));

    const ref = discoveryRef(OWNER, 'turdus');
    await assertSucceeds(setDoc(ref, validDiscovery()));
    await assertFails(
      updateDoc(ref, { updatedAt: new Date('2025-12-31T00:00:00.000Z') }),
    );
    await assertSucceeds(
      updateDoc(ref, { updatedAt: new Date('2026-01-03T00:00:00.000Z') }),
    );
  });

  it('does not allow discoveredAt to move to a later date', async () => {
    const ref = discoveryRef(OWNER, 'turdus');
    await assertSucceeds(setDoc(ref, validDiscovery()));
    await assertFails(
      updateDoc(ref, {
        discoveredAt: new Date('2026-06-01T00:00:00.000Z'),
        syncState: 'synced',
      }),
    );
    await assertSucceeds(
      updateDoc(ref, {
        discoveredAt: new Date('2025-12-01T00:00:00.000Z'),
        syncState: 'synced',
      }),
    );
  });

  it('denies other users and unauthenticated access', async () => {
    await assertSucceeds(setDoc(discoveryRef(OWNER, 'turdus'), validDiscovery()));
    const other = testEnv.authenticatedContext(OTHER).firestore();
    await assertFails(getDoc(doc(other, 'users', OWNER, 'discoveries', 'turdus')));
    await assertFails(
      setDoc(doc(other, 'users', OWNER, 'discoveries', 'newdisc'), validDiscovery({ speciesCode: 'newdisc' })),
    );
    await assertFails(
      getDoc(doc(testEnv.unauthenticatedContext().firestore(), 'users', OWNER, 'discoveries', 'turdus')),
    );
  });
});

describe('unknown paths', () => {
  it('denies every path outside users/{uid}/listenings and discoveries', async () => {
    const db = testEnv.authenticatedContext(OWNER).firestore();
    await assertFails(setDoc(doc(db, 'config', 'app'), { enabled: true }));
    await assertFails(setDoc(doc(db, 'users', OWNER), { role: 'admin' }));
    await assertFails(setDoc(doc(db, 'users', OWNER, 'secrets', 'keys'), { apiKey: 'x' }));
    await assertFails(setDoc(doc(db, 'users', OTHER, 'listenings', LISTENING_ID), validListening()));
    await assertFails(getDoc(doc(db, 'users', OTHER, 'discoveries', 'turdus')));
  });
});
