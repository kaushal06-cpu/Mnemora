import { useEffect, useState } from 'react';
import { getImageBlob } from '../lib/indexedDbStore';
import { dyeForApp, patternLabelForDye, type ContentType, type MemoryEvent, type UniqueImage } from '../lib/types';

interface LoomDetailModalProps {
  event: MemoryEvent;
  image?: UniqueImage;
  allEvents: MemoryEvent[];
  onClose: () => void;
  onToggleHeirloom: (eventId: string) => void;
  onToggleLooseEnd: (eventId: string) => void;
  onApplyCorrection: (event: MemoryEvent, targetType: ContentType, targetFolder: string) => void;
  onDelete: (eventId: string) => void;
}

const CONTENT_TYPES: ContentType[] = [
  'photo',
  'screenshot',
  'document',
  'receipt',
  'art',
  'code',
  'chart',
  'page',
  'chat',
  'search',
];

export function LoomDetailModal({
  event,
  image,
  allEvents,
  onClose,
  onToggleHeirloom,
  onToggleLooseEnd,
  onApplyCorrection,
  onDelete,
}: LoomDetailModalProps) {
  const [blobUrl, setBlobUrl] = useState<string | null>(null);
  const [targetType, setTargetType] = useState<ContentType>(event.contentType);
  const [targetFolder, setTargetFolder] = useState(event.folder ?? '');

  useEffect(() => {
    setTargetType(event.contentType);
    setTargetFolder(event.folder ?? '');
  }, [event]);

  useEffect(() => {
    if (!image) {
      setBlobUrl(null);
      return;
    }
    let active = true;
    let created: string | null = null;
    getImageBlob(image.id).then((blob) => {
      if (!active || !blob) return;
      created = URL.createObjectURL(blob);
      setBlobUrl(created);
    });
    return () => {
      active = false;
      if (created) URL.revokeObjectURL(created);
    };
  }, [image]);

  const sightings = image
    ? image.sightingIds
        .map((id) => allEvents.find((e) => e.id === id))
        .filter((e): e is MemoryEvent => Boolean(e))
        .sort((a, b) => new Date(a.startTime).getTime() - new Date(b.startTime).getTime())
    : [];

  const dye = dyeForApp(event.app);
  const displayImg = blobUrl ?? image?.thumbnail ?? event.thumbnail;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-[#1E2A52]/55 p-4" role="dialog" aria-modal="true" aria-labelledby="detail-title">
      <div className={`w-full max-w-2xl max-h-[90vh] overflow-y-auto bg-[var(--cloth-raised)] p-6 space-y-6 border border-[var(--stitch)] ${event.isHeirloom ? 'loom-heirloom' : ''}`}>
        <div className="flex items-start justify-between gap-4 pb-4 loom-stitch-rule">
          <div className="space-y-1">
            <div className="text-xs text-[var(--cloth-ink-muted)]">
              {event.app} · {patternLabelForDye(dye)}
              {event.sourceOrigin ? ` · ${event.sourceOrigin}` : ''}
              {event.isHeirloom ? ' · Heirloom' : ''}
            </div>
            <h2 id="detail-title" className="font-display text-2xl text-[var(--cloth-ink)] leading-snug">
              {event.screenTitle}
            </h2>
            <div className="text-xs text-[var(--cloth-ink-muted)]">
              {new Date(event.startTime).toLocaleString()} ({event.timezone})
            </div>
          </div>
          <button type="button" onClick={onClose} className="text-sm text-[var(--cloth-ink-muted)] hover:text-[var(--cloth-ink)] shrink-0">
            Close
          </button>
        </div>

        {displayImg && (
          <div className="bg-[var(--cloth-surface)] border border-[var(--stitch-soft)] overflow-hidden">
            <img src={displayImg} alt={event.screenTitle} className="w-full max-h-72 object-contain" />
          </div>
        )}

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-sm">
          <div className="loom-swatch p-3 space-y-1">
            <div className="text-xs text-[var(--cloth-ink-muted)]">Source folder / chat</div>
            <div className="text-[var(--cloth-ink)]">{event.folder ?? event.accountOrChat ?? 'Not recorded'}</div>
          </div>
          <div className="loom-swatch p-3 space-y-1">
            <div className="text-xs text-[var(--cloth-ink-muted)]">Link / path</div>
            <div className="text-[var(--cloth-ink)] break-all">{event.urlOrDeepLink ?? event.filePath ?? 'Not recorded'}</div>
          </div>
        </div>

        {event.visibleText && (
          <div className="space-y-1">
            <div className="text-xs text-[var(--cloth-ink-muted)]">Recorded text (treated strictly as passive data)</div>
            <p className="text-sm leading-relaxed text-[var(--cloth-ink-soft)] whitespace-pre-wrap">{event.visibleText}</p>
          </div>
        )}

        {image && (
          <div className="loom-stitch-top pt-4 space-y-2 text-xs text-[var(--cloth-ink-muted)]">
            <div className="font-medium text-[var(--cloth-ink-soft)]">Image fingerprints</div>
            <div className="break-all">SHA-256: {image.sha256}</div>
            <div>dHash: {image.dhash} · {image.width}×{image.height}</div>
            {sightings.length > 0 && (
              <div className="pt-2 space-y-1">
                <div className="font-medium text-[var(--cloth-ink-soft)]">Sighting trail ({sightings.length})</div>
                {sightings.map((s, idx) => (
                  <div key={s.id} className="text-[var(--cloth-ink)]">
                    {idx === 0 ? 'First seen · ' : 'Seen again · '}
                    {s.app} · {new Date(s.startTime).toLocaleString()}
                  </div>
                ))}
              </div>
            )}
          </div>
        )}

        {/* Layer 9 correction */}
        <div className="loom-stitch-top pt-4 space-y-3">
          <div className="text-xs font-medium text-[var(--cloth-ink-soft)]">Correct &amp; teach future rules (Layer 9)</div>
          <div className="flex flex-wrap gap-2">
            <select
              value={targetType}
              onChange={(e) => setTargetType(e.target.value as ContentType)}
              className="bg-[var(--cloth-bg)] border border-[var(--stitch)] px-3 py-1.5 text-sm text-[var(--cloth-ink)]"
            >
              {CONTENT_TYPES.map((t) => (
                <option key={t} value={t}>{t}</option>
              ))}
            </select>
            <input
              value={targetFolder}
              onChange={(e) => setTargetFolder(e.target.value)}
              placeholder="Folder label"
              className="flex-1 min-w-[140px] bg-[var(--cloth-bg)] border border-[var(--stitch)] px-3 py-1.5 text-sm text-[var(--cloth-ink)]"
            />
            <button
              type="button"
              onClick={() => onApplyCorrection(event, targetType, targetFolder.trim())}
              className="bg-[var(--woad)] text-[#E9ECE6] px-3.5 py-1.5 text-sm font-medium hover:opacity-90"
            >
              Save rule
            </button>
          </div>
        </div>

        <div className="loom-stitch-top pt-4 flex flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap items-center gap-3 text-sm">
            <button
              type="button"
              onClick={() => onToggleHeirloom(event.id)}
              className="border border-[var(--weld)] px-3 py-1.5 text-[var(--weld-ink)] hover:bg-[var(--weld-wash)]"
            >
              {event.isHeirloom ? 'Remove Heirloom gold edge' : 'Pin as Heirloom'}
            </button>
            <button
              type="button"
              onClick={() => onToggleLooseEnd(event.id)}
              className="border border-[var(--cloth-ink-muted)] px-3 py-1.5 text-[var(--cloth-ink)] hover:border-[var(--madder)]"
            >
              {event.unfinished ? 'Mark finished' : 'Keep as loose end'}
            </button>
          </div>
          <button
            type="button"
            onClick={() => {
              onDelete(event.id);
              onClose();
            }}
            className="text-sm text-[var(--madder)] border-b border-[var(--madder)] pb-0.5 hover:opacity-80"
          >
            Delete record
          </button>
        </div>
      </div>
    </div>
  );
}
