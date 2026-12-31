import test from 'node:test';
import assert from 'node:assert/strict';
import { createSeedVault } from './seedData';
import { parseStructuredQuery, runLocalQuery } from './queryEngine';

const FIXED_NOW = new Date(2026, 11, 31, 10, 30, 0, 0);

test('parseStructuredQuery resolves yesterday in local timezone and enables returnAll', () => {
  const q = parseStructuredQuery('What images did I open yesterday?', FIXED_NOW);
  assert.equal(q.timeLabel, 'Yesterday');
  assert.equal(q.returnAll, true);
  assert.ok(q.contentTypes.includes('photo'));
  assert.ok(q.contentTypes.includes('screenshot'));
});

test('runLocalQuery returns ALL yesterday images and surfaces capture pause gap', () => {
  const vault = createSeedVault(FIXED_NOW);
  const res = runLocalQuery(
    'What images did I open yesterday?',
    vault.events,
    vault.images,
    vault.captureGaps,
    vault.faceGroups,
    FIXED_NOW
  );
  assert.equal(res.hasNoRecords, false);
  assert.ok(res.totalMatches >= 5, `Expected >=5 yesterday images, got ${res.totalMatches}`);
  assert.ok(res.gaps.length >= 1, 'Expected yesterday capture pause gap to be surfaced');
});

test('runLocalQuery answers Google & Reddit searches from last week', () => {
  const vault = createSeedVault(FIXED_NOW);
  const res = runLocalQuery(
    'What did I search for on Google or Reddit last week?',
    vault.events,
    vault.images,
    vault.captureGaps,
    vault.faceGroups,
    FIXED_NOW
  );
  assert.equal(res.query.intent, 'search_history');
  assert.ok(res.totalMatches >= 3);
  assert.ok(res.events.every((e) => e.contentType === 'search'));
});

test('runLocalQuery returns unfinished items and first-seen sighting trail', () => {
  const vault = createSeedVault(FIXED_NOW);
  const unfinished = runLocalQuery(
    'What did I leave unfinished?',
    vault.events,
    vault.images,
    vault.captureGaps,
    vault.faceGroups,
    FIXED_NOW
  );
  assert.ok(unfinished.totalMatches >= 3);
  assert.ok(unfinished.events.every((e) => Boolean(e.unfinished)));

  const firstSeen = runLocalQuery(
    'Where did I first see this image, and where else have I seen it?',
    vault.events,
    vault.images,
    vault.captureGaps,
    vault.faceGroups,
    FIXED_NOW
  );
  assert.equal(firstSeen.query.intent, 'first_seen');
  assert.ok(firstSeen.sightingTrail && firstSeen.sightingTrail.length === 3);
  assert.equal(firstSeen.sightingTrail[0].event.app, 'Pinterest');
  assert.equal(firstSeen.sightingTrail[0].isFirstSeen, true);
});

test('runLocalQuery honestly reports when there are no matching records', () => {
  const vault = createSeedVault(FIXED_NOW);
  const res = runLocalQuery(
    'xylophone submarine Blueprint yesterday',
    vault.events,
    vault.images,
    vault.captureGaps,
    vault.faceGroups,
    FIXED_NOW
  );
  assert.equal(res.hasNoRecords, true);
  assert.equal(res.totalMatches, 0);
  assert.match(res.answer, /No matching records/i);
});
