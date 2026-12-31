import { useMemo, useState } from 'react';
import { List, Maximize2, Network, ZoomIn, ZoomOut } from 'lucide-react';
import { buildMemoryGraph } from '../lib/graphBuilder';
import type { FaceGroup, GraphLink, GraphNode, GraphNodeType, MemoryEvent, UniqueImage } from '../lib/types';

interface GraphViewProps {
  events: MemoryEvent[];
  images: UniqueImage[];
  faceGroups: FaceGroup[];
  initialCenterEventId?: string;
  onOpenEvent: (event: MemoryEvent) => void;
}

const NODE_COLORS: Record<GraphNodeType, string> = {
  image: '#7C6CFF',
  file: '#7C6CFF',
  page: '#4F9EEA',
  search: '#35D6C8',
  app: '#9DA0B8',
  folder: '#E8C27A',
  account: '#35D6C8',
  person: '#E8C27A',
  topic: '#6E7BFF',
  session: '#8E92AE',
};

const FILTER_TYPES: { key: GraphNodeType; label: string }[] = [
  { key: 'image', label: 'Images' },
  { key: 'search', label: 'Searches' },
  { key: 'file', label: 'Files' },
  { key: 'app', label: 'Apps' },
  { key: 'folder', label: 'Folders' },
  { key: 'account', label: 'Accounts' },
  { key: 'topic', label: 'Topics' },
  { key: 'person', label: 'People' },
];

export function GraphView({
  events,
  images,
  faceGroups,
  initialCenterEventId,
  onOpenEvent,
}: GraphViewProps) {
  const defaultCenter =
    initialCenterEventId ??
    events.find((e) => e.id === 'ev-morning-gallery')?.id ??
    events[0]?.id ??
    '';

  const [centerEventId, setCenterEventId] = useState(defaultCenter);
  const [maxHops, setMaxHops] = useState(2);
  const [daysBack, setDaysBack] = useState(14);
  const [mode, setMode] = useState<'graph' | 'list'>('graph');
  const [zoom, setZoom] = useState(1);
  const [selectedNodeId, setSelectedNodeId] = useState<string | null>(null);
  const [selectedLinkId, setSelectedLinkId] = useState<string | null>(null);
  const [enabledTypes, setEnabledTypes] = useState<Set<GraphNodeType>>(
    () => new Set(FILTER_TYPES.map((t) => t.key))
  );

  const sinceIso = useMemo(
    () => new Date(Date.now() - daysBack * 86400_000).toISOString(),
    [daysBack]
  );

  const graph = useMemo(
    () =>
      buildMemoryGraph(events, images, faceGroups, {
        centerEventId,
        maxNodes: 50,
        maxHops,
        allowedTypes: Array.from(enabledTypes),
        sinceIso,
      }),
    [events, images, faceGroups, centerEventId, maxHops, enabledTypes, sinceIso]
  );

  // Deterministic clean radial layout centered at (480, 290)
  const positions = useMemo(() => {
    const cx = 480;
    const cy = 290;
    const map = new Map<string, { x: number; y: number }>();
    if (!graph.centerId) return map;

    map.set(graph.centerId, { x: cx, y: cy });

    const adj = new Map<string, string[]>();
    for (const l of graph.links) {
      if (!adj.has(l.source)) adj.set(l.source, []);
      if (!adj.has(l.target)) adj.set(l.target, []);
      adj.get(l.source)!.push(l.target);
      adj.get(l.target)!.push(l.source);
    }

    const ring1 = Array.from(new Set(adj.get(graph.centerId) ?? [])).filter(
      (id) => id !== graph.centerId && graph.nodes.some((n) => n.id === id)
    );
    const ring1Set = new Set(ring1);
    const ring2 = graph.nodes
      .map((n) => n.id)
      .filter((id) => id !== graph.centerId && !ring1Set.has(id));

    ring1.forEach((id, i) => {
      const angle = (i / Math.max(1, ring1.length)) * Math.PI * 2 - Math.PI / 2;
      const r = ring1.length > 8 ? 148 : 132;
      map.set(id, { x: cx + Math.cos(angle) * r, y: cy + Math.sin(angle) * r });
    });

    ring2.forEach((id, i) => {
      const angle = (i / Math.max(1, ring2.length)) * Math.PI * 2 - Math.PI / 2 + 0.2;
      const r = 248;
      map.set(id, { x: cx + Math.cos(angle) * r, y: cy + Math.sin(angle) * r });
    });

    return map;
  }, [graph]);

  const selectedNode: GraphNode | undefined = graph.nodes.find((n) => n.id === selectedNodeId);
  const selectedLink: GraphLink | undefined = graph.links.find((l) => l.id === selectedLinkId);

  function toggleType(t: GraphNodeType) {
    setEnabledTypes((prev) => {
      const next = new Set(prev);
      if (next.has(t) && next.size > 1) next.delete(t);
      else next.add(t);
      return next;
    });
  }

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 className="text-2xl sm:text-3xl font-semibold tracking-tight text-[var(--text)]">
            Memory Graph
          </h2>
          <p className="text-sm text-[var(--text-muted)] mt-1">
            Showing <span className="font-mono tabular-nums">{graph.nodes.length}</span> connected nodes (capped at 50) and{' '}
            <span className="font-mono tabular-nums">{graph.links.length}</span> explainable links. Tap any line to inspect its evidence.
          </p>
        </div>

        <div className="flex items-center gap-2">
          <div className="inline-flex rounded-xl border border-[var(--border)] bg-[var(--surface)] p-1">
            <button
              type="button"
              onClick={() => setMode('graph')}
              className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-medium transition-colors ${
                mode === 'graph' ? 'bg-[var(--violet)] text-white' : 'text-[var(--text-secondary)]'
              }`}
            >
              <Network className="h-3.5 w-3.5" />
              Graph
            </button>
            <button
              type="button"
              onClick={() => setMode('list')}
              className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-medium transition-colors ${
                mode === 'list' ? 'bg-[var(--violet)] text-white' : 'text-[var(--text-secondary)]'
              }`}
            >
              <List className="h-3.5 w-3.5" />
              List view
            </button>
          </div>
        </div>
      </div>

      {/* Filter & Time toolbar */}
      <div className="mn-card p-4 flex flex-col gap-3">
        <div className="flex flex-wrap items-center gap-1.5">
          {FILTER_TYPES.map((ft) => {
            const active = enabledTypes.has(ft.key);
            return (
              <button
                key={ft.key}
                type="button"
                onClick={() => toggleType(ft.key)}
                className={`rounded-lg px-2.5 py-1 text-xs font-medium border transition-colors ${
                  active
                    ? 'border-[var(--border-strong)] bg-[var(--bg-subtle)] text-[var(--text)]'
                    : 'border-transparent text-[var(--text-muted)] opacity-60 hover:opacity-100'
                }`}
              >
                <span
                  className="inline-block h-2 w-2 rounded-full mr-1.5"
                  style={{ backgroundColor: NODE_COLORS[ft.key] }}
                />
                {ft.label}
              </button>
            );
          })}
        </div>

        <div className="flex flex-wrap items-center justify-between gap-4 pt-2 border-t border-[var(--border)] text-xs text-[var(--text-muted)]">
          <div className="flex items-center gap-3">
            <label htmlFor="graph-days" className="whitespace-nowrap">
              Time window: <span className="font-mono tabular-nums text-[var(--text)]">last {daysBack}d</span>
            </label>
            <input
              id="graph-days"
              type="range"
              min={1}
              max={14}
              value={daysBack}
              onChange={(e) => setDaysBack(Number(e.target.value))}
              className="w-28 sm:w-40 accent-[var(--violet)]"
            />
          </div>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => setMaxHops((h) => (h >= 3 ? 2 : h + 1))}
              className="rounded-lg border border-[var(--border)] px-3 py-1.5 text-xs font-medium text-[var(--text-secondary)] hover:border-[var(--violet)] hover:text-[var(--text)] transition-colors"
            >
              {maxHops >= 3 ? 'Compact (2 hops)' : 'Expand neighbors (3 hops)'}
            </button>
            {mode === 'graph' && (
              <>
                <button
                  type="button"
                  aria-label="Zoom out graph"
                  onClick={() => setZoom((z) => Math.max(0.65, Number((z - 0.15).toFixed(2))))}
                  className="h-8 w-8 rounded-lg border border-[var(--border)] flex items-center justify-center hover:border-[var(--border-strong)]"
                >
                  <ZoomOut className="h-3.5 w-3.5" />
                </button>
                <button
                  type="button"
                  aria-label="Zoom in graph"
                  onClick={() => setZoom((z) => Math.min(1.6, Number((z + 0.15).toFixed(2))))}
                  className="h-8 w-8 rounded-lg border border-[var(--border)] flex items-center justify-center hover:border-[var(--border-strong)]"
                >
                  <ZoomIn className="h-3.5 w-3.5" />
                </button>
                <button
                  type="button"
                  aria-label="Reset graph zoom"
                  onClick={() => setZoom(1)}
                  className="h-8 w-8 rounded-lg border border-[var(--border)] flex items-center justify-center hover:border-[var(--border-strong)]"
                >
                  <Maximize2 className="h-3.5 w-3.5" />
                </button>
              </>
            )}
          </div>
        </div>
      </div>

      {/* Main content + Evidence sidebar */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-5 items-stretch">
        <div className="lg:col-span-8 mn-card overflow-hidden">
          {graph.nodes.length === 0 ? (
            <div className="p-12 text-center text-sm text-[var(--text-muted)]">
              No nodes match this time window or filter. Try expanding the slider.
            </div>
          ) : mode === 'graph' ? (
            <div className="relative h-[480px] sm:h-[560px] w-full overflow-hidden bg-[var(--bg-subtle)]">
              <svg
                viewBox="0 0 960 580"
                className="h-full w-full select-none"
                style={{ transform: `scale(${zoom})`, transformOrigin: 'center center' }}
                role="img"
                aria-label="Interactive Memory Graph"
              >
                {/* Links */}
                {graph.links.map((link) => {
                  const a = positions.get(link.source);
                  const b = positions.get(link.target);
                  if (!a || !b) return null;
                  const active = link.id === selectedLinkId;
                  const stroke =
                    link.type === 'same_image'
                      ? '#E8C27A'
                      : link.type === 'searched_then_opened'
                        ? '#35D6C8'
                        : active
                          ? '#7C6CFF'
                          : 'rgba(142,146,174,0.38)';
                  return (
                    <g
                      key={link.id}
                      className="cursor-pointer"
                      onClick={() => {
                        setSelectedLinkId(link.id);
                        setSelectedNodeId(null);
                      }}
                    >
                      <line
                        x1={a.x}
                        y1={a.y}
                        x2={b.x}
                        y2={b.y}
                        stroke="transparent"
                        strokeWidth={14}
                      />
                      <line
                        x1={a.x}
                        y1={a.y}
                        x2={b.x}
                        y2={b.y}
                        stroke={stroke}
                        strokeWidth={active ? 3 : link.type === 'same_image' ? 2.4 : 1.4}
                        strokeDasharray={link.type === 'similar_image' ? '4 4' : undefined}
                      />
                    </g>
                  );
                })}

                {/* Nodes */}
                {graph.nodes.map((node) => {
                  const p = positions.get(node.id);
                  if (!p) return null;
                  const isCenter = node.id === graph.centerId;
                  const isSelected = node.id === selectedNodeId;
                  const color = NODE_COLORS[node.type];
                  const r = isCenter ? 24 : node.type === 'image' || node.type === 'search' ? 16 : 12;
                  const shortLabel = node.label.length > 18 ? `${node.label.slice(0, 17)}…` : node.label;

                  return (
                    <g
                      key={node.id}
                      transform={`translate(${p.x}, ${p.y})`}
                      className="cursor-pointer"
                      onClick={() => {
                        setSelectedNodeId(node.id);
                        setSelectedLinkId(null);
                      }}
                    >
                      {(isCenter || isSelected) && (
                        <circle
                          r={r + 6}
                          fill="none"
                          stroke={isSelected ? '#E8C27A' : color}
                          strokeWidth={1.6}
                          strokeOpacity={0.7}
                        />
                      )}
                      <circle
                        r={r}
                        fill={isCenter ? '#151826' : color}
                        fillOpacity={isCenter ? 1 : 0.9}
                        stroke={color}
                        strokeWidth={isCenter ? 2.8 : 1.2}
                      />
                      <text
                        y={r + 15}
                        textAnchor="middle"
                        fontSize={isCenter ? 12 : 10.5}
                        fontWeight={isCenter ? 600 : 500}
                        fill="var(--text)"
                      >
                        {shortLabel}
                      </text>
                    </g>
                  );
                })}
              </svg>
            </div>
          ) : (
            <div className="divide-y divide-[var(--border)] max-h-[560px] overflow-y-auto mn-scrollbar">
              {graph.links.map((link) => {
                const src = graph.nodes.find((n) => n.id === link.source);
                const tgt = graph.nodes.find((n) => n.id === link.target);
                const active = link.id === selectedLinkId;
                return (
                  <button
                    key={link.id}
                    type="button"
                    onClick={() => {
                      setSelectedLinkId(link.id);
                      setSelectedNodeId(null);
                    }}
                    className={`w-full px-5 py-3.5 text-left transition-colors ${
                      active ? 'bg-[var(--violet-soft)]' : 'hover:bg-[var(--bg-subtle)]'
                    }`}
                  >
                    <div className="flex flex-wrap items-center gap-2 text-sm text-[var(--text)]">
                      <span className="font-medium truncate max-w-[200px]">{src?.label}</span>
                      <span className="text-xs font-mono text-[var(--teal)]">→ {link.label} →</span>
                      <span className="font-medium truncate max-w-[200px]">{tgt?.label}</span>
                    </div>
                    <p className="text-xs text-[var(--text-muted)] mt-1">{link.reason}</p>
                  </button>
                );
              })}
            </div>
          )}
        </div>

        {/* Explainable Inspector */}
        <aside className="lg:col-span-4 mn-card p-5 flex flex-col justify-between gap-4">
          <div className="space-y-4">
            <h3 className="text-base font-semibold text-[var(--text)]">Connection inspector</h3>

            {selectedLink ? (
              <div className="space-y-3 text-sm">
                <div className="text-xs font-medium text-[var(--teal)] capitalize">
                  Link type: {selectedLink.label}
                </div>
                <p className="text-[var(--text)] leading-relaxed">{selectedLink.reason}</p>
                <div className="rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] p-3 space-y-1">
                  <div className="text-[11px] text-[var(--text-muted)]">Evidence</div>
                  <div className="text-xs font-mono text-[var(--text-secondary)] break-words">
                    {selectedLink.evidence}
                  </div>
                </div>
                <div className="text-xs text-[var(--text-muted)] font-mono tabular-nums">
                  Confidence: {Math.round(selectedLink.confidence * 100)}%
                </div>
              </div>
            ) : selectedNode ? (
              <div className="space-y-3 text-sm">
                <div className="text-xs text-[var(--violet)] capitalize font-medium">
                  {selectedNode.type} node
                </div>
                <div className="text-base font-semibold text-[var(--text)] leading-snug">
                  {selectedNode.label}
                </div>
                {selectedNode.subtitle && (
                  <p className="text-xs text-[var(--text-muted)]">{selectedNode.subtitle}</p>
                )}
                <p className="text-xs text-[var(--text-muted)] font-mono tabular-nums">
                  Connected links: {selectedNode.degree}
                </p>
                {selectedNode.eventId && (
                  <div className="flex flex-wrap gap-2 pt-2">
                    <button
                      type="button"
                      onClick={() => setCenterEventId(selectedNode.eventId!)}
                      className="rounded-xl border border-[var(--border-strong)] px-3 py-1.5 text-xs font-medium text-[var(--text)] hover:border-[var(--violet)]"
                    >
                      Center graph here
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        const ev = events.find((e) => e.id === selectedNode.eventId);
                        if (ev) onOpenEvent(ev);
                      }}
                      className="rounded-xl bg-[var(--violet)] px-3 py-1.5 text-xs font-medium text-white"
                    >
                      Open detail
                    </button>
                  </div>
                )}
              </div>
            ) : (
              <p className="text-sm text-[var(--text-muted)] leading-relaxed">
                Select any node to recenter or expand its neighborhood, or tap any connecting line to see why two memories are linked and what evidence backs it.
              </p>
            )}
          </div>

          <div className="pt-4 border-t border-[var(--border)] space-y-2 text-xs text-[var(--text-muted)]">
            <div className="flex items-center justify-between">
              <span>Gold line</span>
              <span className="text-[var(--gold)]">Same unique image</span>
            </div>
            <div className="flex items-center justify-between">
              <span>Teal line</span>
              <span className="text-[var(--teal)]">Searched then opened</span>
            </div>
            <div className="flex items-center justify-between">
              <span>Dashed line</span>
              <span>Similar image descriptors</span>
            </div>
          </div>
        </aside>
      </div>
    </div>
  );
}
