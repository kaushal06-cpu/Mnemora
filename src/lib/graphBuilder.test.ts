import test from 'node:test';
import assert from 'node:assert/strict';
import { createSeedVault } from './seedData';
import { buildMemoryGraph } from './graphBuilder';

test('buildMemoryGraph enforces maxNodes cap and attaches explainable evidence to every link', () => {
  const vault = createSeedVault(new Date(2026, 11, 31, 10, 30, 0, 0));
  const graph = buildMemoryGraph(vault.events, vault.images, vault.faceGroups, {
    centerEventId: 'ev-morning-gallery',
    maxNodes: 15,
    maxHops: 2,
  });

  assert.equal(graph.centerId, 'event:ev-morning-gallery');
  assert.ok(graph.nodes.length <= 15);
  assert.ok(graph.links.length > 0);
  for (const link of graph.links) {
    assert.ok(link.reason.length > 5, 'Every link must explain why items are connected');
    assert.ok(link.evidence.length > 3, 'Every link must include concrete evidence');
  }
});

test('buildMemoryGraph links same_image sightings across Pinterest, Telegram, and Gallery', () => {
  const vault = createSeedVault(new Date(2026, 11, 31, 10, 30, 0, 0));
  const graph = buildMemoryGraph(vault.events, vault.images, vault.faceGroups, {
    centerEventId: 'ev-morning-gallery',
    maxNodes: 50,
    maxHops: 2,
  });
  const sameImgLinks = graph.links.filter((l) => l.type === 'same_image');
  assert.ok(sameImgLinks.length >= 2, 'Expected same_image links connecting Kyoto sightings');
});
