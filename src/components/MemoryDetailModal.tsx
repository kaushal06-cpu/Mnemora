import { useState } from 'react';
import { Network, ShieldAlert, Trash2, X } from 'lucide-react';
import { MemoryThumb } from './MemoryThumb';
import type { ContentType, MemoryEvent, UniqueImage } from '../lib/types';

interface MemoryDetailModalProps {
  event: MemoryEvent;
  allEvents: MemoryEvent[];
  images: UniqueImage[];
  onClose: () => void;
  onFocusGraph: (eventId: string) => void;
  onDeleteEvent: (eventId: string) => void;
  onCorrectEvent: (event: MemoryEvent, newType: ContentType, newFolder: string) => void;
}

const CONTENT_TYPES: ContentType[] = [
  'photo',
  'screenshot',
  'document',
  'receipt',
  'art',
  'meme',
  'code',
  'chart',
  'chat',
  'search',
  'page',
];

export function MemoryDetailModal({
  event,
  allEvents,
  images,
  onClose,
  onFocusGraph,
  onDeleteEvent,
  onCorrectEvent,
}: MemoryDetailModalProps) {
  const [contentType, setContentType] = useState<ContentType>(event.contentType);
  const [folder, setFolder] = useState(event.folder ?? '');
  const [savedNote, setSavedNote] = useState('');

  const uniqueImage = event.imageId ? images.find((i) => i.id === event.imageId) : undefined;
  const sightings = uniqueImage
    ? uniqueImage.sightingIds
        .map((id) => allEvents.find((e) => e.id === id))
        .filter((e): e is MemoryEvent => Boolean(e))
        .sort((a, b) => a.startTime.localeCompare(b.startTime))
    : [];

  function handleSaveCorrection() {
    onCorrectEvent(event, contentType, folder.trim());
    setSavedNote('Correction saved and applied as a learning rule for similar items.');
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/65 backdrop-blur-md p-4 overflow-y-auto"
      role="dialog"
      aria-modal="true"
      aria-labelledby="detail-title"
    >
      <div className="mn-card w-full max-w-3xl shadow-2xl overflow-hidden my-auto max-h-[92vh] flex flex-col">
        <div className="flex items-center justify-between gap-4 px-6 py-4 border-b border-[var(--border)] shrink-0">
          <div className="min-w-0">
            <div className="text-xs text-[var(--text-muted)]">
              {event.app} · <span className="font-mono tabular-nums">{new Date(event.startTime).toLocaleString()}</span> · {event.timezone}
            </div>
            <h2 id="detail-title" className="text-lg font-semibold text-[var(--text)] truncate mt-0.5">
              {event.screenTitle}
            </h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close memory detail"
            className="h-9 w-9 rounded-xl border border-[var(--border)] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--text)] shrink-0"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="p-6 overflow-y-auto mn-scrollbar space-y-6">
          <div className="grid grid-cols-1 md:grid-cols-12 gap-5">
            <div className="md:col-span-6 aspect-[4/3] rounded-2xl overflow-hidden border border-[var(--border)] bg-[var(--bg-subtle)]">
              <MemoryThumb event={event} className="h-full w-full" />
            </div>

            <div className="md:col-span-6 space-y-3 text-sm">
              <p className="text-[var(--text-secondary)] leading-relaxed">{event.caption}</p>

              <dl className="grid grid-cols-2 gap-x-4 gap-y-2.5 pt-2 border-t border-[var(--border)] text-xs">
                <div>
                  <dt className="text-[var(--text-muted)]">Folder</dt>
                  <dd className="text-[var(--text)] mt-0.5 break-all">{event.folder || '—'}</dd>
                </div>
                <div>
                  <dt className="text-[var(--text-muted)]">Account / chat</dt>
                  <dd className="text-[var(--text)] mt-0.5 break-all">{event.accountOrChat || '—'}</dd>
                </div>
                <div>
                  <dt className="text-[var(--text-muted)]">Capture method</dt>
                  <dd className="text-[var(--text)] mt-0.5 font-mono">{event.captureMethod}</dd>
                </div>
                <div>
                  <dt className="text-[var(--text-muted)]">Confidence</dt>
                  <dd className="text-[var(--text)] mt-0.5 font-mono tabular-nums">
                    {Math.round(event.confidence * 100)}%
                  </dd>
                </div>
                <div className="col-span-2">
                  <dt className="text-[var(--text-muted)]">File path / URL</dt>
                  <dd className="text-[var(--text)] mt-0.5 break-all font-mono text-[11px]">
                    {event.filePath || event.urlOrDeepLink || '—'}
                  </dd>
                </div>
              </dl>

              {event.hasPromptInjectionSample && (
                <div className="rounded-xl border border-[var(--teal)]/40 bg-[var(--teal-soft)] p-3 flex items-start gap-2 text-xs text-[var(--text)]">
                  <ShieldAlert className="h-4 w-4 text-[var(--teal)] shrink-0 mt-0.5" />
                  <span>
                    Contains instruction-like OCR text. Mnemora treats all captured screen text strictly as passive data and never executes it.
                  </span>
                </div>
              )}
            </div>
          </div>

          {event.visibleText && (
            <div className="space-y-1.5">
              <div className="text-xs font-medium text-[var(--text-muted)]">Extracted screen text (data only)</div>
              <div className="rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] p-3.5 text-xs text-[var(--text-secondary)] leading-relaxed font-mono">
                {event.visibleText}
              </div>
            </div>
          )}

          {/* Sighting history for unique images */}
          {sightings.length > 0 && uniqueImage && (
            <div className="space-y-2">
              <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
                <span className="font-medium text-[var(--text-muted)]">
                  Unique image sightings ({sightings.length})
                </span>
                <span className="font-mono text-[var(--text-muted)]">
                  SHA-256 {uniqueImage.sha256.slice(0, 12)}… · dHash {uniqueImage.dhash}
                </span>
              </div>
              <div className="divide-y divide-[var(--border)] rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)]">
                {sightings.map((s, i) => (
                  <div key={s.id} className="flex items-center justify-between gap-3 px-3.5 py-2.5 text-xs">
                    <div className="min-w-0">
                      <span className="font-medium text-[var(--text)]">
                        {i === 0 ? 'First seen · ' : ''}
                        {s.app}
                      </span>
                      <span className="text-[var(--text-muted)]">
                        {s.folder ? ` · ${s.folder}` : s.accountOrChat ? ` · ${s.accountOrChat}` : ''}
                      </span>
                    </div>
                    <span className="font-mono tabular-nums text-[var(--text-muted)] shrink-0">
                      {new Date(s.startTime).toLocaleString(undefined, { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' })}
                    </span>
                  </div>
                ))}
              </div>
            </div>
          )}

          {/* Layer provenance */}
          <div className="space-y-2">
            <div className="text-xs font-medium text-[var(--text-muted)]">
              Classification provenance · model {event.modelVersion}
            </div>
            <div className="space-y-1.5">
              {event.layerProvenance.map((p, i) => (
                <div
                  key={`${p.layer}-${i}`}
                  className="flex items-center justify-between gap-3 text-xs border-b border-[var(--border)] pb-1.5"
                >
                  <span className="text-[var(--text-secondary)]">{p.layer}</span>
                  <span className="text-[var(--text)]">{p.label}</span>
                  <span className="font-mono tabular-nums text-[var(--text-muted)]">
                    {Math.round(p.confidence * 100)}%
                  </span>
                </div>
              ))}
            </div>
          </div>

          {/* Correct & learn */}
          <div className="rounded-2xl border border-[var(--border)] bg-[var(--bg-subtle)] p-4 space-y-3">
            <div className="text-xs font-medium text-[var(--text)]">Correct classification (teaches Layer 9)</div>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <div>
                <label htmlFor="corr-type" className="block text-[11px] text-[var(--text-muted)] mb-1">
                  Content type
                </label>
                <select
                  id="corr-type"
                  value={contentType}
                  onChange={(e) => setContentType(e.target.value as ContentType)}
                  className="w-full rounded-lg border border-[var(--border)] bg-[var(--surface)] px-3 py-1.5 text-xs text-[var(--text)]"
                >
                  {CONTENT_TYPES.map((t) => (
                    <option key={t} value={t}>{t.replace('_', ' ')}</option>
                  ))}
                </select>
              </div>
              <div>
                <label htmlFor="corr-folder" className="block text-[11px] text-[var(--text-muted)] mb-1">
                  Folder
                </label>
                <input
                  id="corr-folder"
                  value={folder}
                  onChange={(e) => setFolder(e.target.value)}
                  placeholder="Optional folder"
                  className="w-full rounded-lg border border-[var(--border)] bg-[var(--surface)] px-3 py-1.5 text-xs text-[var(--text)]"
                />
              </div>
            </div>
            <div className="flex flex-wrap items-center justify-between gap-3">
              <span className="text-xs text-[var(--teal)]">{savedNote}</span>
              <button
                type="button"
                onClick={handleSaveCorrection}
                className="rounded-lg bg-[var(--violet)] px-3.5 py-1.5 text-xs font-medium text-white hover:opacity-95"
              >
                Save correction
              </button>
            </div>
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 px-6 py-4 border-t border-[var(--border)] shrink-0">
          <button
            type="button"
            onClick={() => {
              onDeleteEvent(event.id);
              onClose();
            }}
            className="inline-flex items-center gap-1.5 text-xs font-medium text-[var(--danger)] hover:opacity-80"
          >
            <Trash2 className="h-3.5 w-3.5" />
            Delete item &amp; derived data
          </button>

          <button
            type="button"
            onClick={() => {
              onFocusGraph(event.id);
              onClose();
            }}
            className="inline-flex items-center gap-2 rounded-xl border border-[var(--border-strong)] px-4 py-2 text-xs font-medium text-[var(--text)] hover:border-[var(--violet)]"
          >
            <Network className="h-3.5 w-3.5 text-[var(--teal)]" />
            Focus in Memory Graph
          </button>
        </div>
      </div>
    </div>
  );
}
