import { useState, type ChangeEvent, type FormEvent } from 'react';
import { CheckCircle2, CopyCheck, ImagePlus, Link2, Sparkles, X } from 'lucide-react';
import {
  analyzeImageFileInBrowser,
  checkImageDuplicate,
  ENGINE_MODEL_VERSION,
  inferContentType,
  type DuplicateCheckResult,
} from '../lib/hashAndClassify';
import type { AppName, MemoryEvent, UniqueImage } from '../lib/types';

interface SaveMemoryModalProps {
  existingImages: UniqueImage[];
  onClose: () => void;
  onSave: (event: MemoryEvent, newImage?: UniqueImage, existingImageIdToAppend?: string) => void;
}

const APPS: AppName[] = [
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

export function SaveMemoryModal({ existingImages, onClose, onSave }: SaveMemoryModalProps) {
  const [title, setTitle] = useState('');
  const [app, setApp] = useState<AppName>('Chrome');
  const [folder, setFolder] = useState('');
  const [accountOrChat, setAccountOrChat] = useState('');
  const [url, setUrl] = useState('');
  const [text, setText] = useState('');
  const [isUnfinished, setIsUnfinished] = useState(false);

  const [analyzing, setAnalyzing] = useState(false);
  const [fileError, setFileError] = useState('');
  const [fileMeta, setFileMeta] = useState<{
    name: string;
    sizeBytes: number;
    mimeType: string;
    sha256: string;
    dhash: string;
    width: number;
    height: number;
    dominantColors: string[];
    thumbnailDataUrl: string;
    dup: DuplicateCheckResult;
  } | null>(null);

  async function handleFileChange(e: ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0];
    if (!file) return;
    setFileError('');
    if (!file.type.startsWith('image/')) {
      setFileError('Please choose an image file (JPEG, PNG, WebP).');
      return;
    }
    setAnalyzing(true);
    try {
      const analysis = await analyzeImageFileInBrowser(file);
      const dup = checkImageDuplicate(analysis.sha256, analysis.dhash, existingImages);
      setFileMeta({
        name: file.name,
        sizeBytes: file.size,
        mimeType: file.type,
        ...analysis,
        dup,
      });
      if (!title) setTitle(file.name);
      if (app === 'Chrome') setApp('Gallery');
    } catch (err) {
      setFileError(err instanceof Error ? err.message : 'Failed to analyze image.');
    } finally {
      setAnalyzing(false);
    }
  }

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    const cleanTitle = title.trim() || fileMeta?.name || url.trim();
    if (!cleanTitle) {
      setFileError('Add a title, link, note, or image before saving.');
      return;
    }

    const nowIso = new Date().toISOString();
    const tz = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
    const inferred = inferContentType({
      title: cleanTitle,
      text,
      url: url.trim() || undefined,
      fileName: fileMeta?.name,
      width: fileMeta?.width,
      height: fileMeta?.height,
      hasImage: Boolean(fileMeta),
    });

    const eventId = `ev-${Date.now()}`;
    const shouldReuseImage = fileMeta && (fileMeta.dup.status === 'exact' || fileMeta.dup.status === 'near') && fileMeta.dup.matchedImage;
    const newImageId = fileMeta && !shouldReuseImage ? `img-${Date.now()}` : undefined;
    const imageId = shouldReuseImage ? fileMeta.dup.matchedImage!.id : newImageId;

    const tags = Array.from(
      new Set(
        `${cleanTitle} ${text}`
          .toLowerCase()
          .replace(/[^\p{L}\p{N}\s]/gu, ' ')
          .split(/\s+/)
          .filter((w) => w.length >= 4)
          .slice(0, 6)
      )
    );

    const event: MemoryEvent = {
      id: eventId,
      startTime: nowIso,
      endTime: nowIso,
      timezone: tz,
      app,
      screenTitle: cleanTitle,
      folder: folder.trim() || undefined,
      accountOrChat: accountOrChat.trim() || undefined,
      urlOrDeepLink: url.trim() || undefined,
      filePath: fileMeta ? `${folder.trim() || 'Shared'}/${fileMeta.name}` : undefined,
      visibleText: text.trim(),
      thumbnail: fileMeta?.thumbnailDataUrl,
      visualKind: fileMeta ? 'image' : inferred.contentType === 'receipt' ? 'receipt' : inferred.contentType === 'code' ? 'code' : 'document',
      captureMethod: fileMeta ? 'manual_import' : 'share_target',
      confidence: inferred.confidence,
      imageId,
      sessionId: `sess-manual-${new Date().toISOString().slice(0, 10)}`,
      contentType: inferred.contentType,
      categoryPath: inferred.categoryPath,
      tags,
      caption: text.trim() || `${cleanTitle} saved manually via Mnemora.`,
      colors: fileMeta?.dominantColors ?? ['#7C6CFF', '#35D6C8'],
      layerProvenance: [
        {
          layer: fileMeta ? 'Layer 1+2 · SHA-256 & dHash' : 'Share target',
          label: shouldReuseImage
            ? `${fileMeta.dup.status === 'exact' ? 'Exact' : 'Near'} match linked`
            : inferred.reason,
          confidence: inferred.confidence,
          modelVersion: ENGINE_MODEL_VERSION,
        },
      ],
      modelVersion: ENGINE_MODEL_VERSION,
      needsReview: inferred.confidence < 0.65,
      reviewReason: inferred.confidence < 0.65 ? 'Low initial heuristic confidence — confirm category in Review.' : undefined,
      faceGroupIds: [],
      unfinished: isUnfinished ? { state: 'draft', progressLabel: 'Saved to finish later' } : undefined,
      isSample: false,
    };

    const newImage: UniqueImage | undefined =
      fileMeta && newImageId
        ? {
            id: newImageId,
            sha256: fileMeta.sha256,
            dhash: fileMeta.dhash,
            width: fileMeta.width,
            height: fileMeta.height,
            mimeType: fileMeta.mimeType,
            thumbnail: fileMeta.thumbnailDataUrl,
            dominantColors: fileMeta.dominantColors,
            sightingIds: [eventId],
            fileName: fileMeta.name,
            sizeBytes: fileMeta.sizeBytes,
          }
        : undefined;

    onSave(event, newImage, shouldReuseImage ? fileMeta.dup.matchedImage!.id : undefined);
    onClose();
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/65 backdrop-blur-md p-4 overflow-y-auto"
      role="dialog"
      aria-modal="true"
      aria-labelledby="save-memory-title"
    >
      <div className="mn-card w-full max-w-xl p-6 shadow-2xl my-auto">
        <div className="flex items-center justify-between gap-4 mb-5">
          <div>
            <h2 id="save-memory-title" className="text-xl font-semibold text-[var(--text)]">
              Save to Mnemora
            </h2>
            <p className="text-xs text-[var(--text-muted)] mt-0.5">
              Share a link, note, or image. Images run real SHA-256 and perceptual dHash checks locally.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close save memory dialog"
            className="h-9 w-9 rounded-xl border border-[var(--border)] flex items-center justify-center text-[var(--text-muted)] hover:text-[var(--text)]"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="space-y-4">
          <label className="block cursor-pointer rounded-2xl border border-dashed border-[var(--border-strong)] bg-[var(--bg-subtle)] p-4 hover:border-[var(--violet)] transition-colors">
            <input type="file" accept="image/*" onChange={handleFileChange} className="sr-only" />
            {fileMeta ? (
              <div className="flex items-start gap-4">
                <img
                  src={fileMeta.thumbnailDataUrl}
                  alt={fileMeta.name}
                  className="h-20 w-20 rounded-xl object-cover border border-[var(--border)] shrink-0"
                />
                <div className="min-w-0 flex-1 space-y-1">
                  <div className="text-sm font-medium text-[var(--text)] truncate">{fileMeta.name}</div>
                  <div className="text-xs font-mono text-[var(--text-muted)] truncate tabular-nums">
                    SHA-256 {fileMeta.sha256.slice(0, 14)}… · dHash {fileMeta.dhash}
                  </div>
                  <div className="flex items-center gap-1.5 text-xs pt-0.5">
                    {fileMeta.dup.status === 'distinct' ? (
                      <>
                        <CheckCircle2 className="h-3.5 w-3.5 text-[var(--teal)] shrink-0" />
                        <span className="text-[var(--teal)]">{fileMeta.dup.explanation}</span>
                      </>
                    ) : (
                      <>
                        <CopyCheck className="h-3.5 w-3.5 text-[var(--gold)] shrink-0" />
                        <span className="text-[var(--gold)]">{fileMeta.dup.explanation}</span>
                      </>
                    )}
                  </div>
                  <div className="flex items-center gap-1.5 pt-1">
                    {fileMeta.dominantColors.map((hex) => (
                      <span
                        key={hex}
                        className="h-3 w-3 rounded-full border border-white/20"
                        style={{ backgroundColor: hex }}
                        title={hex}
                      />
                    ))}
                    <span className="text-[11px] font-mono text-[var(--text-muted)] tabular-nums">
                      {fileMeta.width}×{fileMeta.height}
                    </span>
                  </div>
                </div>
              </div>
            ) : (
              <div className="flex items-center gap-3 text-sm text-[var(--text-secondary)]">
                <ImagePlus className="h-5 w-5 text-[var(--violet)] shrink-0" />
                <div>
                  <span className="font-medium text-[var(--text)]">
                    {analyzing ? 'Computing SHA-256 & perceptual hash…' : 'Import an image to check for duplicates'}
                  </span>
                  <div className="text-xs text-[var(--text-muted)]">
                    Processed strictly inside your browser — never uploaded.
                  </div>
                </div>
              </div>
            )}
          </label>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="sm-title" className="block text-xs font-medium text-[var(--text-secondary)] mb-1">
                Title
              </label>
              <input
                id="sm-title"
                value={title}
                onChange={(e) => setTitle(e.target.value)}
                placeholder="e.g. Kyoto cafe sketch"
                className="w-full rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] px-3 py-2 text-sm text-[var(--text)] placeholder:text-[var(--text-muted)] focus:border-[var(--violet)] focus:outline-none"
              />
            </div>
            <div>
              <label htmlFor="sm-app" className="block text-xs font-medium text-[var(--text-secondary)] mb-1">
                Source app
              </label>
              <select
                id="sm-app"
                value={app}
                onChange={(e) => setApp(e.target.value as AppName)}
                className="w-full rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] px-3 py-2 text-sm text-[var(--text)] focus:border-[var(--violet)] focus:outline-none"
              >
                {APPS.map((a) => (
                  <option key={a} value={a}>
                    {a}
                  </option>
                ))}
              </select>
            </div>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div>
              <label htmlFor="sm-folder" className="block text-xs font-medium text-[var(--text-secondary)] mb-1">
                Folder (optional)
              </label>
              <input
                id="sm-folder"
                value={folder}
                onChange={(e) => setFolder(e.target.value)}
                placeholder="DCIM/Kyoto"
                className="w-full rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] px-3 py-2 text-sm text-[var(--text)] placeholder:text-[var(--text-muted)] focus:border-[var(--violet)] focus:outline-none"
              />
            </div>
            <div>
              <label htmlFor="sm-account" className="block text-xs font-medium text-[var(--text-secondary)] mb-1">
                Account or chat (optional)
              </label>
              <input
                id="sm-account"
                value={accountOrChat}
                onChange={(e) => setAccountOrChat(e.target.value)}
                placeholder="@handle or chat name"
                className="w-full rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] px-3 py-2 text-sm text-[var(--text)] placeholder:text-[var(--text-muted)] focus:border-[var(--violet)] focus:outline-none"
              />
            </div>
          </div>

          <div>
            <label htmlFor="sm-url" className="block text-xs font-medium text-[var(--text-secondary)] mb-1">
              URL or deep link (optional)
            </label>
            <div className="relative">
              <Link2 className="h-4 w-4 text-[var(--text-muted)] absolute left-3 top-2.5" />
              <input
                id="sm-url"
                value={url}
                onChange={(e) => setUrl(e.target.value)}
                placeholder="https://…"
                className="w-full rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] pl-9 pr-3 py-2 text-sm text-[var(--text)] placeholder:text-[var(--text-muted)] focus:border-[var(--violet)] focus:outline-none"
              />
            </div>
          </div>

          <div>
            <label htmlFor="sm-text" className="block text-xs font-medium text-[var(--text-secondary)] mb-1">
              Visible text or note
            </label>
            <textarea
              id="sm-text"
              rows={2}
              value={text}
              onChange={(e) => setText(e.target.value)}
              placeholder="Paste text, OCR excerpt, or why you saved this…"
              className="w-full rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] px-3 py-2 text-sm text-[var(--text)] placeholder:text-[var(--text-muted)] focus:border-[var(--violet)] focus:outline-none"
            />
          </div>

          <label className="flex items-center gap-2.5 text-xs text-[var(--text-secondary)] cursor-pointer select-none">
            <input
              type="checkbox"
              checked={isUnfinished}
              onChange={(e) => setIsUnfinished(e.target.checked)}
              className="h-4 w-4 rounded accent-[var(--violet)]"
            />
            Mark as unfinished (draft or half-read item to resume later)
          </label>

          {fileError && <p className="text-xs text-[var(--danger)]">{fileError}</p>}

          <div className="flex items-center justify-end gap-3 pt-2">
            <button
              type="button"
              onClick={onClose}
              className="rounded-xl px-4 py-2 text-sm font-medium text-[var(--text-secondary)] hover:text-[var(--text)]"
            >
              Cancel
            </button>
            <button
              type="submit"
              className="inline-flex items-center gap-2 rounded-xl bg-[var(--violet)] px-5 py-2 text-sm font-medium text-white hover:opacity-95 transition-opacity"
            >
              <Sparkles className="h-4 w-4" />
              Save memory
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
