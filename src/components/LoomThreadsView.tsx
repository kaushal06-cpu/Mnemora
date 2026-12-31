import { useMemo, useState, type PointerEvent } from 'react';
import { buildMemoryGraph } from '../lib/graphBuilder';
import type { FaceGroup, GraphLink, GraphNode, MemoryEvent, UniqueImage } from '../lib/types';

interface LoomThreadsViewProps {
  events: MemoryEvent[];
  images: UniqueImage[];
  faceGroups: FaceGroup[];
  onOpenEvent: (event: MemoryEvent) => void;
}

const NODE_DYE: Record<string, string> = {
  image: 'var(--madder)',
  file: 'var(--madder)',
  search: 'var(--woad)',
  page: 'var(--woad)',
  account: 'var(--verdigris)',
  folder: 'var(--weld)',
  person: 'var(--weld)',
  app: 'var(--cloth-ink-muted)',
  topic: 'var(--verdigris)',
  session: 'var(--cloth-ink-muted)',
};

export function LoomThreadsView({ events, images, faceGroups, onOpenEvent }: LoomThreadsViewProps) {
  const [plainList, setPlainList] = useState(false);
  const [selectedLinkId, setSelectedLinkId] = useState<string | null>(null);
  const [dragOffsets, setDragOffsets] = useState<Record<string, { dx: number; dy: number }>>({});
  const [draggingId, setDraggingId] = useState<string | null>(null);
  const [dragOrigin, setDragOrigin] = useState<{ x: number; y: number; dx: number; dy: number } | null>(null);

  const centerId = events[0]?.id ?? '';
  const graph = useMemo(
    () =>
      centerId
        ? buildMemoryGraph(events, images, faceGroups, { centerEventId: centerId, maxNodes: 40, maxHops: 2 })
        : { centerId: '', nodes: [], links: [], availableExpandCount: 0 },
    [events, images, faceGroups, centerId]
  );

  const basePositions = useMemo(() => {
    const cx = 420;
    const cy = 240;
    const map = new Map<string, { x: number; y: number }>();
    if (!graph.centerId) return map;
    map.set(graph.centerId, { x: cx, y: cy });
    const rest = graph.nodes.filter((n) => n.id !== graph.centerId);
    rest.forEach((n, i) => {
      const angle = (i / Math.max(1, rest.length)) * Math.PI * 2 - Math.PI / 2;
      const r = i % 2 === 0 ? 132 : 184;
      map.set(n.id, { x: cx + Math.cos(angle) * r, y: cy + Math.sin(angle) * r });
    });
    return map;
  }, [graph]);

  function getPos(id: string) {
    const b = basePositions.get(id) ?? { x: 420, y: 240 };
    const off = dragOffsets[id] ?? { dx: 0, dy: 0 };
    return { x: b.x + off.dx, y: b.y + off.dy };
  }

  function startDrag(e: PointerEvent<SVGGElement>, node: GraphNode) {
    e.currentTarget.setPointerCapture(e.pointerId);
    const cur = dragOffsets[node.id] ?? { dx: 0, dy: 0 };
    setDraggingId(node.id);
    setDragOrigin({ x: e.clientX, y: e.clientY, dx: cur.dx, dy: cur.dy });
    if (typeof navigator !== 'undefined' && 'vibrate' in navigator) {
      navigator.vibrate?.(6);
    }
  }

  function moveDrag(e: PointerEvent<SVGGElement>, node: GraphNode) {
    if (draggingId !== node.id || !dragOrigin) return;
    const dx = dragOrigin.dx + (e.clientX - dragOrigin.x);
    const dy = dragOrigin.dy + (e.clientY - dragOrigin.y);
    setDragOffsets((prev) => {
      const next: Record<string, { dx: number; dy: number }> = { ...prev, [node.id]: { dx, dy } };
      // Linked neighbours gently follow the pulled thread
      const linked = graph.links
        .filter((l) => l.source === node.id || l.target === node.id)
        .map((l) => (l.source === node.id ? l.target : l.source));
      for (const nId of linked) {
        const prevN = prev[nId] ?? { dx: 0, dy: 0 };
        next[nId] = { dx: prevN.dx + (dx - (prev[node.id]?.dx ?? 0)) * 0.28, dy: prevN.dy + (dy - (prev[node.id]?.dy ?? 0)) * 0.28 };
      }
      return next;
    });
  }

  function endDrag() {
    setDraggingId(null);
    setDragOrigin(null);
  }

  const selectedLink: GraphLink | undefined = graph.links.find((l) => l.id === selectedLinkId);

  return (
    <div className="space-y-8">
      <header className="pb-5 loom-stitch-rule flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-3xl sm:text-4xl text-[var(--cloth-ink)]">Threads</h1>
          <p className="text-sm text-[var(--cloth-ink-muted)] mt-1">
            Connections drawn as dyed threads. Pull any point and linked memories follow it; tap a thread to see why.
          </p>
        </div>
        <button
          type="button"
          onClick={() => setPlainList((v) => !v)}
          className="text-sm border-b border-[var(--cloth-ink-muted)] pb-0.5 text-[var(--cloth-ink-soft)] hover:text-[var(--cloth-ink)]"
        >
          {plainList ? 'Show thread loom' : 'Plain list view'}
        </button>
      </header>

      {graph.nodes.length === 0 ? (
        <div className="loom-gap p-8 max-w-2xl space-y-2">
          <h2 className="font-display text-2xl text-[var(--cloth-ink)]">No threads woven yet</h2>
          <p className="text-sm leading-relaxed text-[var(--cloth-ink-soft)]">
            Once real events, images, searches, or notes are recorded, Mnemora draws the connecting threads between matching files, folders, apps, and people here. Every thread explains why two items belong together.
          </p>
        </div>
      ) : plainList ? (
        <div className="divide-y divide-[var(--stitch-soft)] max-w-3xl">
          {graph.links.map((link) => {
            const src = graph.nodes.find((n) => n.id === link.source);
            const tgt = graph.nodes.find((n) => n.id === link.target);
            return (
              <div key={link.id} className="py-3.5 space-y-1">
                <div className="text-sm text-[var(--cloth-ink)]">
                  <span className="font-medium">{src?.label}</span>
                  <span className="text-[var(--madder)] mx-2">— {link.label} —</span>
                  <span className="font-medium">{tgt?.label}</span>
                </div>
                <p className="text-xs text-[var(--cloth-ink-muted)]">{link.reason} · {link.evidence}</p>
              </div>
            );
          })}
        </div>
      ) : (
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
          <div className="lg:col-span-8 loom-swatch p-2">
            <svg viewBox="0 0 840 480" className="w-full h-[420px] sm:h-[460px] touch-none select-none" role="img" aria-label="Interactive Memory Threads">
              {graph.links.map((link) => {
                const a = getPos(link.source);
                const b = getPos(link.target);
                const active = link.id === selectedLinkId;
                const midX = (a.x + b.x) / 2;
                const midY = (a.y + b.y) / 2 + 12;
                return (
                  <g key={link.id} className="cursor-pointer" onClick={() => setSelectedLinkId(link.id)}>
                    <path d={`M${a.x} ${a.y} Q ${midX} ${midY} ${b.x} ${b.y}`} stroke="transparent" strokeWidth={14} fill="none" />
                    <path
                      d={`M${a.x} ${a.y} Q ${midX} ${midY} ${b.x} ${b.y}`}
                      stroke={active ? 'var(--madder)' : link.type === 'same_image' ? 'var(--weld)' : 'var(--cloth-ink-muted)'}
                      strokeWidth={active ? 2.6 : 1.5}
                      strokeDasharray={link.type === 'similar_image' ? '5 4' : undefined}
                      fill="none"
                      opacity={active ? 1 : 0.65}
                    />
                  </g>
                );
              })}

              {graph.nodes.map((node) => {
                const p = getPos(node.id);
                const isCenter = node.id === graph.centerId;
                const color = NODE_DYE[node.type] ?? 'var(--cloth-ink)';
                return (
                  <g
                    key={node.id}
                    transform={`translate(${p.x}, ${p.y})`}
                    onPointerDown={(e) => startDrag(e, node)}
                    onPointerMove={(e) => moveDrag(e, node)}
                    onPointerUp={endDrag}
                    onDoubleClick={() => {
                      if (node.eventId) {
                        const ev = events.find((x) => x.id === node.eventId);
                        if (ev) onOpenEvent(ev);
                      }
                    }}
                    className="cursor-grab active:cursor-grabbing"
                  >
                    <circle r={isCenter ? 13 : 9} fill={color} stroke="var(--cloth-bg)" strokeWidth={2.5} />
                    <text y={isCenter ? 28 : 23} textAnchor="middle" fontSize={12} fill="var(--cloth-ink)">
                      {node.label.length > 18 ? `${node.label.slice(0, 17)}…` : node.label}
                    </text>
                  </g>
                );
              })}
            </svg>
          </div>

          <aside className="lg:col-span-4 space-y-4">
            <h2 className="font-display text-xl text-[var(--cloth-ink)]">Why linked</h2>
            {selectedLink ? (
              <div className="loom-swatch p-4 space-y-2 text-sm">
                <div className="font-medium text-[var(--madder)]">{selectedLink.label}</div>
                <p className="text-[var(--cloth-ink)] leading-relaxed">{selectedLink.reason}</p>
                <div className="text-xs text-[var(--cloth-ink-muted)] pt-2 loom-stitch-top">
                  Evidence: {selectedLink.evidence}
                </div>
              </div>
            ) : (
              <p className="text-sm leading-relaxed text-[var(--cloth-ink-muted)]">
                Tap any connecting thread on the cloth to read its reason and evidence. Double-tap a memory point to open its original record.
              </p>
            )}
          </aside>
        </div>
      )}
    </div>
  );
}
