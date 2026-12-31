import { useState, type FormEvent } from 'react';
import {
  ENGINE_MODEL_VERSION,
  analyzeImageFileInBrowser,
  applyCorrectionRules,
  checkImageDuplicate,
  inferContentType,
} from '../lib/hashAndClassify';
import { putImageBlob } from '../lib/indexedDbStore';
import type { AppName, CorrectionRule, MemoryEvent, UniqueImage } from '../lib/types';

interface AddMemoryModalProps {
  existingImages: UniqueImage[];
  correctionRules: CorrectionRule[];
  onClose: () => void;
  onSave: (event: MemoryEvent, newImage?: UniqueImage, updatedImage?: UniqueImage) => Promise<void>;
}

const APP_CHOICES: AppName[] = [
  'Gallery',
  'Google Photos',
  'Chrome',
  'Google',
  'Instagram',
  'Telegram',
  'Reddit',
  'X',
  'Pinterest',
  'YouTube',
  'WhatsApp',
  'Files',
  'Notes',
  'Other',
];

export function AddMemoryModal({
  existingImages,
  correctionRules,
  onClose,
  onSave,
}: AddMemoryModalProps) {
  const [title, setTitle] = useState('');
  const [app, setApp] = useState<AppName>('Notes');
  const [folder, setFolder] = useState('');
  const [url, setUrl] = useState('');
  const [notes, setNotes] = useState('');
  const [isHeirloom, setIsHeirloom] = useState(false);
  const [unfinishedState, setUnfinishedState] = useState<'' | 'open_page' | 'draft' | 'half_read'>('');
  const [file, setFile] = useState<File | null>(null);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    const trimmedTitle = title.trim() || file?.name || '';
    if (!trimmedTitle) {
      setError('Enter a title or pick an image file first.');
      return;
    }

    setSaving(true);
    try {
      const nowIso = new Date().toISOString();
      const eventId = `ev-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
      let imageId: string | undefined;
      let newImage: UniqueImage | undefined;
      let updatedImage: UniqueImage | undefined;
      let thumbnail: string | undefined;
      let width: number | undefined;
      let height: number | undefined;
      let dominantColors: string[] = [];
      let dupNote = '';

      if (file) {
        const analysis = await analyzeImageFileInBrowser(file);
        width = analysis.width;
        height = analysis.height;
        thumbnail = analysis.thumbnailDataUrl;
        dominantColors = analysis.dominantColors;

        const dup = checkImageDuplicate(analysis.sha256, analysis.dhash, existingImages);
        dupNote = dup.explanation;

        if ((dup.status === 'exact' || dup.status === 'near') && dup.matchedImage) {
          imageId = dup.matchedImage.id;
          updatedImage = {
            ...dup.matchedImage,
            sightingIds: [...dup.matchedImage.sightingIds, eventId],
          };
        } else {
          imageId = `img-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
          const blobRes = await putImageBlob(imageId, file);
          if (!blobRes.ok) {
            setError(blobRes.error ?? 'Failed to save image binary into IndexedDB.');
            setSaving(false);
            return;
          }
          newImage = {
            id: imageId,
            sha256: analysis.sha256,
            dhash: analysis.dhash,
            width: analysis.width,
            height: analysis.height,
            mimeType: file.type || 'image/jpeg',
            thumbnail: analysis.thumbnailDataUrl,
            dominantColors: analysis.dominantColors,
            sightingIds: [eventId],
            fileName: file.name,
            sizeBytes: file.size,
          };
        }
      }

      const inferred = inferContentType({
        title: trimmedTitle,
        text: notes,
        url: url.trim() || undefined,
        fileName: file?.name,
        width,
        height,
        hasImage: Boolean(file),
      });

      const baseEvent: MemoryEvent = {
        id: eventId,
        startTime: nowIso,
        endTime: new Date(Date.now() + 2 * 60_000).toISOString(),
        timezone: Intl.DateTimeFormat().resolvedOptions().timeZone || 'Local',
        app,
        screenTitle: trimmedTitle,
        folder: folder.trim() || undefined,
        urlOrDeepLink: url.trim() || undefined,
        filePath: file?.name,
        visibleText: notes.trim(),
        thumbnail,
        visualKind: file ? 'image' : undefined,
        captureMethod: file ? 'manual_import' : 'share_target',
        confidence: inferred.confidence,
        imageId,
        sessionId: `sess-${nowIso.slice(0, 10)}`,
        contentType: inferred.contentType,
        categoryPath: inferred.categoryPath,
        tags: [],
        caption: dupNote || inferred.reason,
        colors: dominantColors,
        layerProvenance: [
          {
            layer: file ? 'Layer 1–2 · Hash & Heuristic' : 'Layer 3 · Manual Note',
            label: inferred.contentType,
            confidence: inferred.confidence,
            modelVersion: ENGINE_MODEL_VERSION,
          },
        ],
        modelVersion: ENGINE_MODEL_VERSION,
        needsReview: inferred.confidence < 0.65,
        reviewReason: inferred.confidence < 0.65 ? 'Low-signal manual entry' : undefined,
        faceGroupIds: [],
        unfinished: unfinishedState
          ? { state: unfinishedState, progressLabel: 'Saved to loose ends' }
          : undefined,
        sourceOrigin: file ? 'imported' : 'shared',
        isHeirloom,
      };

      const { event: finalEvent } = applyCorrectionRules(baseEvent, correctionRules);
      await onSave(finalEvent, newImage, updatedImage);
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not save memory.');
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-[#1E2A52]/55 p-4" role="dialog" aria-modal="true" aria-labelledby="add-memory-title">
      <div className="w-full max-w-lg max-h-[90vh] overflow-y-auto bg-[var(--cloth-raised)] border border-[var(--stitch)] p-6 space-y-5">
        <div className="flex items-start justify-between gap-4 pb-3 loom-stitch-rule">
          <div>
            <h2 id="add-memory-title" className="font-display text-2xl text-[var(--cloth-ink)]">
              Add a real memory
            </h2>
            <p className="text-xs text-[var(--cloth-ink-muted)] mt-0.5">
              Saved directly to IndexedDB. Image files are stored as binary blobs and checked with SHA-256 &amp; dHash.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="text-sm text-[var(--cloth-ink-muted)] hover:text-[var(--cloth-ink)]"
          >
            Close
          </button>
        </div>

        {error && (
          <div className="border border-[var(--madder)] bg-[var(--madder-wash)] px-4 py-2.5 text-sm text-[var(--madder)]">
            {error}
          </div>
        )}

        <form onSubmit={handleSubmit} className="space-y-4">
          <div className="space-y-1">
            <label htmlFor="add-title" className="block text-xs text-[var(--cloth-ink-soft)]">Title</label>
            <input
              id="add-title"
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              placeholder="What did you open, read, or make?"
              className="w-full bg-[var(--cloth-bg)] border border-[var(--stitch)] px-3 py-2 text-sm text-[var(--cloth-ink)] focus:border-[var(--madder)] focus:outline-none"
            />
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div className="space-y-1">
              <label htmlFor="add-app" className="block text-xs text-[var(--cloth-ink-soft)]">Source app</label>
              <select
                id="add-app"
                value={app}
                onChange={(e) => setApp(e.target.value as AppName)}
                className="w-full bg-[var(--cloth-bg)] border border-[var(--stitch)] px-3 py-2 text-sm text-[var(--cloth-ink)]"
              >
                {APP_CHOICES.map((name) => (
                  <option key={name} value={name}>{name}</option>
                ))}
              </select>
            </div>
            <div className="space-y-1">
              <label htmlFor="add-folder" className="block text-xs text-[var(--cloth-ink-soft)]">Folder or chat (optional)</label>
              <input
                id="add-folder"
                value={folder}
                onChange={(e) => setFolder(e.target.value)}
                placeholder="e.g. Camera, Downloads"
                className="w-full bg-[var(--cloth-bg)] border border-[var(--stitch)] px-3 py-2 text-sm text-[var(--cloth-ink)]"
              />
            </div>
          </div>

          <div className="space-y-1">
            <label htmlFor="add-url" className="block text-xs text-[var(--cloth-ink-soft)]">Link or address (optional)</label>
            <input
              id="add-url"
              value={url}
              onChange={(e) => setUrl(e.target.value)}
              placeholder="https://…"
              className="w-full bg-[var(--cloth-bg)] border border-[var(--stitch)] px-3 py-2 text-sm text-[var(--cloth-ink)]"
            />
          </div>

          <div className="space-y-1">
            <label htmlFor="add-notes" className="block text-xs text-[var(--cloth-ink-soft)]">Text or note (optional)</label>
            <textarea
              id="add-notes"
              rows={3}
              value={notes}
              onChange={(e) => setNotes(e.target.value)}
              placeholder="Visible text or your own note…"
              className="w-full bg-[var(--cloth-bg)] border border-[var(--stitch)] px-3 py-2 text-sm text-[var(--cloth-ink)]"
            />
          </div>

          <div className="space-y-1">
            <label htmlFor="add-file" className="block text-xs text-[var(--cloth-ink-soft)]">Image file (optional)</label>
            <input
              id="add-file"
              type="file"
              accept="image/*"
              onChange={(e) => setFile(e.target.files?.[0] ?? null)}
              className="block w-full text-xs text-[var(--cloth-ink-soft)] file:mr-3 file:border file:border-[var(--stitch)] file:bg-[var(--cloth-bg)] file:px-3 file:py-1.5 file:text-xs file:text-[var(--cloth-ink)]"
            />
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 pt-1">
            <label className="inline-flex items-center gap-2 text-sm text-[var(--cloth-ink)] cursor-pointer">
              <input
                type="checkbox"
                checked={isHeirloom}
                onChange={(e) => setIsHeirloom(e.target.checked)}
                className="accent-[var(--weld)]"
              />
              Mark as Heirloom (gold edge)
            </label>
            <select
              value={unfinishedState}
              onChange={(e) => setUnfinishedState(e.target.value as '' | 'open_page' | 'draft' | 'half_read')}
              aria-label="Loose end status"
              className="bg-[var(--cloth-bg)] border border-[var(--stitch)] px-2.5 py-1.5 text-xs text-[var(--cloth-ink)]"
            >
              <option value="">Finished item</option>
              <option value="open_page">Loose end: Open page</option>
              <option value="draft">Loose end: Draft</option>
              <option value="half_read">Loose end: Half-read</option>
            </select>
          </div>

          <div className="flex items-center justify-end gap-3 pt-3 loom-stitch-top">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-2 text-sm text-[var(--cloth-ink-soft)]"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={saving}
              className="bg-[var(--madder)] text-[#E9ECE6] px-5 py-2 text-sm font-medium hover:opacity-90 disabled:opacity-50"
            >
              {saving ? 'Saving…' : 'Keep in Mnemora'}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
