import test from 'node:test';
import assert from 'node:assert/strict';
import {
  applyCorrectionRules,
  assignFaceCluster,
  checkImageDuplicate,
  computeDHashFromLuminance,
  computeSha256Hex,
  hammingDistance,
} from './hashAndClassify';
import type { MemoryEvent, UniqueImage } from './types';

test('computeSha256Hex is deterministic and 64 chars', async () => {
  const bytes = new TextEncoder().encode('mnemora-test-image');
  const h1 = await computeSha256Hex(bytes);
  const h2 = await computeSha256Hex(bytes);
  assert.equal(h1, h2);
  assert.equal(h1.length, 64);
});

test('dHash and Hamming distance detect identical and near-identical images', () => {
  const gradA = Array.from({ length: 72 }, (_, i) => (i % 9) * 20);
  const gradB = gradA.map((v, i) => (i === 4 ? v + 30 : v));
  const hashA = computeDHashFromLuminance(gradA);
  const hashB = computeDHashFromLuminance(gradB);

  assert.equal(hashA.length, 16);
  assert.equal(hammingDistance(hashA, hashA), 0);
  assert.ok(hammingDistance(hashA, hashB) <= 4);
});

test('checkImageDuplicate finds exact SHA-256 and near dHash matches', () => {
  const existing: UniqueImage[] = [
    {
      id: 'img-1',
      sha256: 'aaaa1111bbbb2222cccc3333dddd4444eeee5555ffff66660000111122223333',
      dhash: '000000000000ffff',
      width: 800,
      height: 600,
      mimeType: 'image/jpeg',
      thumbnail: '',
      dominantColors: [],
      sightingIds: ['ev-1'],
      fileName: 'orig.jpg',
      sizeBytes: 1000,
    },
  ];

  const exact = checkImageDuplicate(existing[0].sha256, 'ffffffffffffffff', existing);
  assert.equal(exact.status, 'exact');

  const near = checkImageDuplicate('9999'.repeat(16), '000000000000fffe', existing);
  assert.equal(near.status, 'near');
  assert.equal(near.hammingDistance, 1);

  const distinct = checkImageDuplicate('8888'.repeat(16), 'ffff0000ffff0000', existing);
  assert.equal(distinct.status, 'distinct');
});

test('assignFaceCluster never merges ambiguous look-alike candidates', () => {
  const merged = assignFaceCluster(0.91, 0.72);
  assert.equal(merged.action, 'merge');

  const narrowMargin = assignFaceCluster(0.88, 0.84);
  assert.equal(narrowMargin.action, 'unsure');

  const lowSim = assignFaceCluster(0.55, 0.41);
  assert.equal(lowSim.action, 'new_cluster');
});

test('applyCorrectionRules updates matching future/existing records', () => {
  const ev: MemoryEvent = {
    id: 'ev-r',
    startTime: new Date().toISOString(),
    endTime: new Date().toISOString(),
    timezone: 'UTC',
    app: 'Files',
    screenTitle: 'Roastery receipt',
    visibleText: 'Total $46.33',
    captureMethod: 'media_store',
    confidence: 0.54,
    sessionId: 's1',
    contentType: 'screenshot',
    categoryPath: ['Capture', 'Screenshot'],
    tags: ['receipt'],
    caption: 'Receipt scan',
    colors: [],
    layerProvenance: [],
    modelVersion: 'test',
    needsReview: true,
    faceGroupIds: [],
  };

  const { event, matchedRuleIds } = applyCorrectionRules(ev, [
    {
      id: 'rule-1',
      createdAt: new Date().toISOString(),
      matchApp: 'Files',
      matchKeyword: 'receipt',
      targetType: 'receipt',
      targetCategoryPath: ['Finance', 'Receipt'],
      appliedCount: 0,
    },
  ]);

  assert.deepEqual(matchedRuleIds, ['rule-1']);
  assert.equal(event.contentType, 'receipt');
  assert.deepEqual(event.categoryPath, ['Finance', 'Receipt']);
  assert.equal(event.needsReview, false);
});
