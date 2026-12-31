import test from 'node:test';
import assert from 'node:assert/strict';
import { buildMemoryGraph } from './graphBuilder';
import type { MemoryEvent, UniqueImage } from './types';

// Test-only fixtures (never shipped in app code)
function makeEvent(id: string, app: MemoryEvent['app'], title: string, imageId?: string): MemoryEvent {
  return {
    id,
    startTime: new Date(2026, 11, 30, 10, 0, 0, 0).toISOString(),
    endTime: new Date(2026, 11, 30, 10, 2, 0, 0).toISOString(),
    timezone: 'UTC',
    app,
    screenTitle: title,
    visibleText: '',
    captureMethod: 'media_store',
    confidence: 0.9,
    imageId,
    sessionId: 's1',
    contentType: 'photo',
    categoryPath: ['Visual', 'Photo'],
    tags: ['test'],
    caption: title,
    colors: [],
    layerProvenance: [],
    modelVersion: 'test',
    needsReview: false,
    faceGroupIds: [],
  };
}

test('buildMemoryGraph enforces maxNodes cap and attaches explainable evidence to every link', () => {
  const img: UniqueImage = {
    id: 'img-1',
    sha256: '4f8e21a9b0c3d5e7',
    dhash: '9c3a7e1b52d4f086',
    width: 100,
    height: 100,
    mimeType: 'image/jpeg',
    thumbnail: '',
    dominantColors: [],
    sightingIds: ['e1', 'e2'],
    sizeBytes: 100,
  };
  const events = [
    makeEvent('e1', 'Pinterest', 'First sighting', 'img-1'),
    makeEvent('e2', 'Gallery', 'Second sighting', 'img-1'),
  ];
  const graph = buildMemoryGraph(events, [img], [], {
    centerEventId: 'e2',
    maxNodes: 15,
    maxHops: 2,
  });

  assert.equal(graph.centerId, 'event:e2');
  assert.ok(graph.nodes.length <= 15);
  assert.ok(graph.links.some((l) => l.type === 'same_image'));
  for (const link of graph.links) {
    assert.ok(link.reason.length > 5);
    assert.ok(link.evidence.length > 3);
  }
});
