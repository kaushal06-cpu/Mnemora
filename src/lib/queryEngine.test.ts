import test from 'node:test';
import assert from 'node:assert/strict';
import { parseStructuredQuery, runLocalQuery } from './queryEngine';
import type { CaptureGap, MemoryEvent, UniqueImage } from './types';

// Test-only fixtures (never imported by shipped app code)
const FIXED_NOW = new Date(2026, 11, 31, 10, 30, 0, 0);

function makeTestEvent(overrides: Partial<MemoryEvent>): MemoryEvent {
  return {
    id: 'ev-default',
    startTime: new Date(2026, 11, 30, 12, 0, 0, 0).toISOString(),
    endTime: new Date(2026, 11, 30, 12, 5, 0, 0).toISOString(),
    timezone: 'UTC',
    app: 'Gallery',
    screenTitle: 'Photo',
    visibleText: '',
    captureMethod: 'media_store',
    confidence: 0.9,
    sessionId: 's1',
    contentType: 'photo',
    categoryPath: ['Visual', 'Photo'],
    tags: [],
    caption: 'Test event',
    colors: [],
    layerProvenance: [],
    modelVersion: 'test',
    needsReview: false,
    faceGroupIds: [],
    ...overrides,
  };
}

test('parseStructuredQuery resolves yesterday in local timezone and enables returnAll', () => {
  const q = parseStructuredQuery('What images did I open yesterday?', FIXED_NOW);
  assert.equal(q.timeLabel, 'Yesterday');
  assert.equal(q.returnAll, true);
  assert.ok(q.contentTypes.includes('photo'));
});

test('runLocalQuery returns ALL yesterday images and surfaces capture gap', () => {
  const events: MemoryEvent[] = [
    makeTestEvent({ id: 'e1', app: 'Gallery', screenTitle: 'One' }),
    makeTestEvent({ id: 'e2', app: 'Chrome', screenTitle: 'Two', contentType: 'screenshot' }),
  ];
  const gaps: CaptureGap[] = [
    {
      id: 'g1',
      startTime: new Date(2026, 11, 30, 14, 0, 0, 0).toISOString(),
      endTime: new Date(2026, 11, 30, 14, 45, 0, 0).toISOString(),
      reason: 'user_paused',
      label: 'Paused manually',
    },
  ];
  const res = runLocalQuery('What images did I open yesterday?', events, [], gaps, [], FIXED_NOW);
  assert.equal(res.totalMatches, 2);
  assert.equal(res.gaps.length, 1);
});

test('runLocalQuery refuses to substitute unrelated images for first_seen queries', () => {
  const img: UniqueImage = {
    id: 'img-1',
    sha256: 'abc',
    dhash: '0000000000000000',
    width: 100,
    height: 100,
    mimeType: 'image/jpeg',
    thumbnail: '',
    dominantColors: [],
    sightingIds: ['e1'],
    sizeBytes: 100,
  };
  const events = [makeTestEvent({ id: 'e1', screenTitle: 'Red door', imageId: 'img-1' })];
  const res = runLocalQuery('Where did I first see blue bicycle?', events, [img], [], [], FIXED_NOW);
  assert.equal(res.hasNoRecords, true);
  assert.equal(res.totalMatches, 0);
});

test('runLocalQuery honestly reports empty vault for now_context', () => {
  const res = runLocalQuery('What am I doing right now?', [], [], [], [], FIXED_NOW);
  assert.equal(res.hasNoRecords, true);
  assert.match(res.answer, /No recorded activity/i);
});
