import { useMemo, useState } from 'react';
import { Layers, Upload } from 'lucide-react';
import { MemoryThumb } from './MemoryThumb';
import type { MemoryEvent, UniqueImage } from '../lib/types';

interface LibraryViewProps {
  events: MemoryEvent[];
  images: UniqueImage[];
  onOpenEvent: (event: MemoryEvent) => void;
  onOpenImport: () => void;
}

type CollectionKey = 'all' | 'multi' | 'photos' | 'screenshots' | 'documents' | 'receipts' | 'unfinished';

const COLLECTIONS: { key: CollectionKey; label: string }[] = [
  { key: 'all', label: 'All unique' },
  { key: 'multi', label: 'Multi-sighting' },
  { key: 'photos', label: 'Photos' },
  { key: 'screenshots', label: 'Screenshots' },
  { key: 'documents', label: 'Documents' },
  { key: 'receipts', label: 'Receipts' },
  { key: 'unfinished', label: 'Unfinished' },
];

export function LibraryView({ events, images, onOpenEvent, onOpenImport }: LibraryViewProps) {
  const [collection, setCollection] = useState<CollectionKey>('all');

  const items = useMemo(() => {
    const representedImageIds = new Set<string>();
    const list: { event: MemoryEvent; sightingCount: number; dhash?: string }[] = [];

    const sorted = [...events].sort((a, b) => b.startTime.localeCompare(a.startTime));
    for (const ev of sorted) {
      if (ev.imageId) {
        if (representedImageIds.has(ev.imageId)) continue;
        representedImageIds.add(ev.imageId);
        const img = images.find((i) => i.id === ev.imageId);
        list.push({
          event: ev,
          sightingCount: img?.sightingIds.length ?? 1,
          dhash: img?.dhash,
        });
      } else {
        list.push({ event: ev, sightingCount: 1 });
      }
    }

    return list.filter(({ event, sightingCount }) => {
      if (collection === 'multi') return sightingCount > 1;
      if (collection === 'photos') return event.contentType === 'photo' || event.contentType === 'art';
      if (collection === 'screenshots') return event.contentType === 'screenshot';
      if (collection === 'documents') return event.contentType === 'document' || event.contentType === 'code';
      if (collection === 'receipts') return event.contentType === 'receipt';
      if (collection === 'unfinished') return Boolean(event.unfinished);
      return true;
    });
  }, [events, images, collection]);

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 className="text-2xl sm:text-3xl font-semibold tracking-tight text-[var(--text)]">
            Library
          </h2>
          <p className="text-sm text-[var(--text-muted)] mt-1">
            One record per unique image, with every sighting linked through SHA-256 and perceptual dHash.
          </p>
        </div>

        <button
          type="button"
          onClick={onOpenImport}
          className="inline-flex items-center gap-2 rounded-xl border border-[var(--border-strong)] bg-[var(--surface)] px-4 py-2 text-sm font-medium text-[var(--text)] hover:border-[var(--violet)] transition-colors whitespace-nowrap shrink-0"
        >
          <Upload className="h-4 w-4 text-[var(--violet)]" />
          Check or import image
        </button>
      </div>

      {/* Smart collections segmented control */}
      <div className="flex items-center gap-1.5 overflow-x-auto pb-1 mn-scrollbar">
        {COLLECTIONS.map((col) => {
          const active = collection === col.key;
          return (
            <button
              key={col.key}
              type="button"
              onClick={() => setCollection(col.key)}
              className={`rounded-xl px-3.5 py-2 text-xs font-medium transition-colors whitespace-nowrap shrink-0 ${
                active
                  ? 'bg-[var(--violet)] text-white'
                  : 'bg-[var(--surface)] border border-[var(--border)] text-[var(--text-secondary)] hover:text-[var(--text)]'
              }`}
            >
              {col.label}
            </button>
          );
        })}
      </div>

      {items.length === 0 ? (
        <div className="mn-card p-10 text-center">
          <h3 className="text-base font-semibold text-[var(--text)]">Nothing in this collection yet</h3>
          <p className="text-sm text-[var(--text-muted)] mt-1.5">
            Switch collections or import an image to test duplicate matching.
          </p>
        </div>
      ) : (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4 gap-4">
          {items.map(({ event, sightingCount, dhash }) => (
            <button
              key={event.id}
              type="button"
              onClick={() => onOpenEvent(event)}
              className="mn-card overflow-hidden text-left group hover:border-[var(--border-strong)] transition-colors flex flex-col"
            >
              <div className="aspect-[4/3] overflow-hidden bg-[var(--bg-subtle)] relative">
                <MemoryThumb
                  event={event}
                  className="h-full w-full motion-safe:group-hover:scale-[1.03] transition-transform duration-300"
                />
              </div>
              <div className="p-4 flex flex-col gap-1.5 flex-1 justify-between">
                <div>
                  <div className="text-sm font-medium text-[var(--text)] line-clamp-1">
                    {event.screenTitle}
                  </div>
                  <div className="text-xs text-[var(--text-muted)] mt-0.5 truncate">
                    {event.app} · {event.categoryPath.join(' › ')}
                  </div>
                </div>
                <div className="flex items-center justify-between gap-2 pt-2 mt-1 border-t border-[var(--border)] text-[11px] text-[var(--text-muted)]">
                  <span className="inline-flex items-center gap-1 font-mono tabular-nums">
                    <Layers className="h-3 w-3 text-[var(--teal)]" />
                    {sightingCount} sighting{sightingCount === 1 ? '' : 's'}
                  </span>
                  {dhash ? (
                    <span className="font-mono tabular-nums opacity-80">{dhash.slice(0, 8)}</span>
                  ) : (
                    <span className="capitalize">{event.contentType}</span>
                  )}
                </div>
              </div>
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
