import { useEffect, useState } from 'react';
import { getImageBlob } from '../lib/indexedDbStore';
import type { MemoryEvent, UniqueImage } from '../lib/types';

interface LoomPhotosViewProps {
  images: UniqueImage[];
  events: MemoryEvent[];
  onOpenEvent: (event: MemoryEvent) => void;
  onOpenAddDialog: () => void;
}

function SwatchImage({ image }: { image: UniqueImage }) {
  const [blobUrl, setBlobUrl] = useState<string | null>(null);

  useEffect(() => {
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
  }, [image.id]);

  const src = blobUrl ?? image.thumbnail;
  if (!src) {
    return (
      <div className="w-full h-full loom-gap flex items-center justify-center text-xs text-[var(--cloth-ink-muted)] px-2 text-center">
        No preview available
      </div>
    );
  }
  return <img src={src} alt={image.fileName ?? 'Saved photo'} className="w-full h-full object-cover" />;
}

export function LoomPhotosView({ images, events, onOpenEvent, onOpenAddDialog }: LoomPhotosViewProps) {
  return (
    <div className="space-y-8">
      <header className="pb-5 loom-stitch-rule flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-3xl sm:text-4xl text-[var(--cloth-ink)]">Photos</h1>
          <p className="text-sm text-[var(--cloth-ink-muted)] mt-1">
            Each unique image is stored once in IndexedDB with its SHA-256 and perceptual dHash.
          </p>
        </div>
        <button
          type="button"
          onClick={onOpenAddDialog}
          className="bg-[var(--madder)] text-[#E9ECE6] px-4 py-2 text-sm font-medium hover:opacity-90 transition-opacity"
        >
          Import real image
        </button>
      </header>

      {images.length === 0 ? (
        <section className="loom-gap p-8 max-w-2xl space-y-3">
          <h2 className="font-display text-2xl text-[var(--cloth-ink)]">No photos stored yet</h2>
          <p className="text-sm leading-relaxed text-[var(--cloth-ink-soft)]">
            Import a real photo or screenshot from your device to check exact and near-duplicate matching. Images are stored as binary blobs in IndexedDB rather than fragile browser storage.
          </p>
          <p className="text-xs text-[var(--cloth-ink-muted)]">
            On Android, MediaStore watches your chosen folders automatically once permission is granted.
          </p>
        </section>
      ) : (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-6">
          {images.map((img) => {
            const firstEvent = events.find((e) => e.id === img.sightingIds[0] || e.imageId === img.id);
            const isHeirloom = events.some((e) => e.imageId === img.id && e.isHeirloom);
            const sightingsCount = img.sightingIds.length;
            return (
              <button
                key={img.id}
                type="button"
                disabled={!firstEvent}
                onClick={() => firstEvent && onOpenEvent(firstEvent)}
                className={`text-left loom-swatch p-3 space-y-3 transition-colors hover:border-[var(--madder)] disabled:cursor-default ${
                  isHeirloom ? 'loom-heirloom' : ''
                }`}
              >
                <div className="aspect-[4/3] w-full overflow-hidden bg-[var(--cloth-surface)]">
                  <SwatchImage image={img} />
                </div>
                <div className="space-y-1">
                  <div className="font-display text-base text-[var(--cloth-ink)] truncate">
                    {img.fileName ?? firstEvent?.screenTitle ?? 'Unnamed image'}
                  </div>
                  <div className="text-xs text-[var(--cloth-ink-muted)]">
                    {img.width}×{img.height} · {sightingsCount} sighting{sightingsCount === 1 ? '' : 's'}
                    {isHeirloom ? ' · Heirloom' : ''}
                  </div>
                  {firstEvent && (
                    <div className="text-xs text-[var(--cloth-ink-soft)] truncate">
                      {firstEvent.app}
                      {firstEvent.folder ? ` · ${firstEvent.folder}` : ''}
                    </div>
                  )}
                </div>
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}
