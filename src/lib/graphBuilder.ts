import type {
  FaceGroup,
  GraphLink,
  GraphNode,
  GraphNodeType,
  MemoryEvent,
  UniqueImage,
} from './types';

export interface BuiltGraph {
  centerId: string;
  nodes: GraphNode[];
  links: GraphLink[];
  availableExpandCount: number;
}

export interface GraphFilterOptions {
  centerEventId: string;
  maxNodes?: number;
  maxHops?: number;
  allowedTypes?: GraphNodeType[];
  sinceIso?: string;
}

/**
 * Builds an explainable, bounded (~50 nodes max) local Memory Graph centered on an event.
 * Every link carries a human-readable `reason` and concrete `evidence` string.
 */
export function buildMemoryGraph(
  events: MemoryEvent[],
  images: UniqueImage[],
  faceGroups: FaceGroup[],
  options: GraphFilterOptions
): BuiltGraph {
  const maxNodes = options.maxNodes ?? 50;
  const maxHops = options.maxHops ?? 2;
  const sinceMs = options.sinceIso ? new Date(options.sinceIso).getTime() : -Infinity;

  const filteredEvents = events.filter((e) => new Date(e.startTime).getTime() >= sinceMs);
  const centerEvent =
    filteredEvents.find((e) => e.id === options.centerEventId) ??
    filteredEvents[0] ??
    events[0];

  if (!centerEvent) {
    return { centerId: '', nodes: [], links: [], availableExpandCount: 0 };
  }

  const allNodes = new Map<string, GraphNode>();
  const allLinks = new Map<string, GraphLink>();

  const addNode = (node: Omit<GraphNode, 'degree'>) => {
    if (!allNodes.has(node.id)) {
      allNodes.set(node.id, { ...node, degree: 0 });
    }
  };

  const addLink = (link: GraphLink) => {
    const revKey = `${link.target}::${link.source}::${link.type}`;
    if (!allLinks.has(link.id) && !allLinks.has(revKey)) {
      allLinks.set(link.id, link);
    }
  };

  for (const ev of filteredEvents) {
    const evNodeId = `event:${ev.id}`;
    const nodeType: GraphNodeType =
      ev.contentType === 'search'
        ? 'search'
        : ev.contentType === 'page'
          ? 'page'
          : ev.captureMethod === 'media_store'
            ? 'file'
            : 'image';

    addNode({
      id: evNodeId,
      type: nodeType,
      label: ev.searchQuery ? `"${ev.searchQuery}"` : ev.screenTitle,
      subtitle: `${ev.app}${ev.folder ? ` · ${ev.folder}` : ''}`,
      thumbnail: ev.thumbnail,
      timestamp: ev.startTime,
      eventId: ev.id,
      imageId: ev.imageId,
    });

    // App node
    const appId = `app:${ev.app}`;
    addNode({ id: appId, type: 'app', label: ev.app, subtitle: 'App source' });
    addLink({
      id: `${evNodeId}::${appId}::seen_in`,
      source: evNodeId,
      target: appId,
      type: 'seen_in',
      label: 'seen in',
      reason: `Captured inside ${ev.app} using ${ev.captureMethod.replace(/_/g, ' ')}.`,
      evidence: `${new Date(ev.startTime).toLocaleString()} · confidence ${Math.round(ev.confidence * 100)}%`,
      confidence: ev.confidence,
      timestamp: ev.startTime,
    });

    // Folder node
    if (ev.folder) {
      const folderId = `folder:${ev.folder}`;
      addNode({ id: folderId, type: 'folder', label: ev.folder, subtitle: 'Folder' });
      addLink({
        id: `${evNodeId}::${folderId}::saved_to`,
        source: evNodeId,
        target: folderId,
        type: 'saved_to',
        label: 'saved to',
        reason: `Located in folder ${ev.folder}.`,
        evidence: ev.filePath ?? `${ev.app} folder metadata`,
        confidence: ev.confidence,
        timestamp: ev.startTime,
      });
    }

    // Account or chat node
    if (ev.accountOrChat) {
      const accId = `account:${ev.accountOrChat}`;
      addNode({ id: accId, type: 'account', label: ev.accountOrChat, subtitle: ev.app });
      addLink({
        id: `${evNodeId}::${accId}::seen_in`,
        source: evNodeId,
        target: accId,
        type: 'seen_in',
        label: 'seen in',
        reason: `Displayed under account or chat "${ev.accountOrChat}" in ${ev.app}.`,
        evidence: ev.screenTitle,
        confidence: ev.confidence,
        timestamp: ev.startTime,
      });
    }

    // Topic node (top-level category)
    if (ev.categoryPath[0]) {
      const topic = ev.categoryPath[0];
      const topicId = `topic:${topic}`;
      addNode({ id: topicId, type: 'topic', label: topic, subtitle: ev.categoryPath.join(' › ') });
      addLink({
        id: `${evNodeId}::${topicId}::same_topic`,
        source: evNodeId,
        target: topicId,
        type: 'same_topic',
        label: 'same topic',
        reason: `Classified under ${ev.categoryPath.join(' › ')}.`,
        evidence: ev.layerProvenance[0]
          ? `${ev.layerProvenance[0].layer} (${Math.round(ev.layerProvenance[0].confidence * 100)}%)`
          : `Model ${ev.modelVersion}`,
        confidence: ev.confidence,
      });
    }

    // Face groups
    for (const fgId of ev.faceGroupIds) {
      const fg = faceGroups.find((f) => f.id === fgId);
      if (fg) {
        const pId = `person:${fg.id}`;
        addNode({
          id: pId,
          type: 'person',
          label: fg.confirmed ? fg.label : `${fg.label} (Unsure)`,
          subtitle: fg.confirmed ? 'Named person' : 'Awaiting confirmation',
        });
        addLink({
          id: `${evNodeId}::${pId}::same_person`,
          source: evNodeId,
          target: pId,
          type: 'same_person',
          label: 'same person',
          reason: fg.confirmed
            ? `Face cluster confirmed as ${fg.label}.`
            : `Assigned conservatively to unnamed cluster; awaiting review.`,
          evidence: `Separation margin ${fg.similarityMargin.toFixed(2)} · ${fg.modelVersion}`,
          confidence: fg.confirmed ? 0.94 : 0.62,
        });
      }
    }

    // Searched then opened
    if (ev.linkedFromEventId) {
      const src = filteredEvents.find((x) => x.id === ev.linkedFromEventId);
      if (src) {
        const srcId = `event:${src.id}`;
        addLink({
          id: `${srcId}::${evNodeId}::searched_then_opened`,
          source: srcId,
          target: evNodeId,
          type: 'searched_then_opened',
          label: 'searched then opened',
          reason: `Opened immediately after searching "${src.searchQuery ?? src.screenTitle}" in ${src.app}.`,
          evidence: `${src.app} → ${ev.app} within the same session`,
          confidence: 0.93,
          timestamp: ev.startTime,
        });
      }
    }
  }

  // Same unique image links across sightings
  for (const img of images) {
    const validSightings = img.sightingIds.filter((id) => allNodes.has(`event:${id}`));
    for (let i = 0; i < validSightings.length; i++) {
      for (let j = i + 1; j < validSightings.length; j++) {
        const aId = `event:${validSightings[i]}`;
        const bId = `event:${validSightings[j]}`;
        addLink({
          id: `${aId}::${bId}::same_image`,
          source: aId,
          target: bId,
          type: 'same_image',
          label: 'same image',
          reason: `Both sightings match the same unique image record (${img.fileName ?? img.id}).`,
          evidence: `SHA-256 ${img.sha256.slice(0, 12)}… · dHash ${img.dhash}`,
          confidence: 0.98,
        });
      }
    }
  }

  // Similar image links (shared tags / colors between distinct events)
  for (let i = 0; i < filteredEvents.length; i++) {
    for (let j = i + 1; j < filteredEvents.length; j++) {
      const a = filteredEvents[i];
      const b = filteredEvents[j];
      if (!a.thumbnail || !b.thumbnail || a.imageId === b.imageId) continue;
      const sharedTags = a.tags.filter((t) => b.tags.includes(t));
      if (sharedTags.length >= 2) {
        addLink({
          id: `event:${a.id}::event:${b.id}::similar_image`,
          source: `event:${a.id}`,
          target: `event:${b.id}`,
          type: 'similar_image',
          label: 'similar image',
          reason: `Shared visual descriptors: ${sharedTags.slice(0, 3).join(', ')}.`,
          evidence: `${sharedTags.length} matching tags across ${a.app} and ${b.app}`,
          confidence: Number(Math.min(0.89, 0.55 + sharedTags.length * 0.1).toFixed(2)),
        });
      }
    }
  }

  // BFS from centerEvent to select closest nodes up to maxHops and maxNodes
  const adj = new Map<string, string[]>();
  for (const link of allLinks.values()) {
    if (!adj.has(link.source)) adj.set(link.source, []);
    if (!adj.has(link.target)) adj.set(link.target, []);
    adj.get(link.source)!.push(link.target);
    adj.get(link.target)!.push(link.source);
  }

  const centerNodeId = `event:${centerEvent.id}`;
  const visited = new Set<string>([centerNodeId]);
  const queue: { id: string; depth: number }[] = [{ id: centerNodeId, depth: 0 }];
  const selectedIds: string[] = [centerNodeId];

  while (queue.length > 0 && selectedIds.length < maxNodes) {
    const cur = queue.shift()!;
    if (cur.depth >= maxHops) continue;
    const neighbors = adj.get(cur.id) ?? [];
    for (const n of neighbors) {
      if (visited.has(n)) continue;
      const node = allNodes.get(n);
      if (!node) continue;
      if (options.allowedTypes && !options.allowedTypes.includes(node.type) && n !== centerNodeId) {
        continue;
      }
      visited.add(n);
      selectedIds.push(n);
      queue.push({ id: n, depth: cur.depth + 1 });
      if (selectedIds.length >= maxNodes) break;
    }
  }

  const selectedSet = new Set(selectedIds);
  const links = Array.from(allLinks.values()).filter(
    (l) => selectedSet.has(l.source) && selectedSet.has(l.target)
  );

  const degrees = new Map<string, number>();
  for (const l of links) {
    degrees.set(l.source, (degrees.get(l.source) ?? 0) + 1);
    degrees.set(l.target, (degrees.get(l.target) ?? 0) + 1);
  }

  const nodes = selectedIds
    .map((id) => {
      const n = allNodes.get(id)!;
      return { ...n, degree: degrees.get(id) ?? 0 };
    });

  return {
    centerId: centerNodeId,
    nodes,
    links,
    availableExpandCount: Math.max(0, allNodes.size - nodes.length),
  };
}
