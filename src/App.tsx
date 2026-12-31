import { useCallback, useEffect, useRef, useState } from 'react';
import { AddMemoryModal } from './components/AddMemoryModal';
import { LoomAskView } from './components/LoomAskView';
import { LoomDetailModal } from './components/LoomDetailModal';
import {
  AskIcon,
  LooseEndsIcon,
  PhotosIcon,
  SettingsIcon,
  ThreadsIcon,
  TodayIcon,
} from './components/LoomIcons';
import { LoomLooseEndsView } from './components/LoomLooseEndsView';
import { LoomPhotosView } from './components/LoomPhotosView';
import { LoomSettingsView } from './components/LoomSettingsView';
import { LoomThreadsView } from './components/LoomThreadsView';
import { RemembranceStringLogo } from './components/RemembranceStringLogo';
import { TodayClothView } from './components/TodayClothView';
import { ENGINE_MODEL_VERSION, applyCorrectionRules } from './lib/hashAndClassify';
import {
  clearEntireDb,
  createEmptyVault,
  deleteImageBlob,
  loadVaultFromDb,
  saveVaultToDb,
} from './lib/indexedDbStore';
import { runLocalQuery } from './lib/queryEngine';
import { cascadeDeleteEvents, deleteByTimeRange } from './lib/storage';
import type {
  CaptureGap,
  ContentType,
  CorrectionRule,
  LogoStudy,
  MemoryEvent,
  UniqueImage,
  VaultState,
} from './lib/types';

type TabId = 'today' | 'ask' | 'photos' | 'threads' | 'loose_ends' | 'settings';

const THEME_PREF_KEY = 'mnemora_night_mode';
const TAB_PREF_KEY = 'mnemora_active_tab';

const NAV_ITEMS: { id: TabId; label: string; Icon: typeof TodayIcon }[] = [
  { id: 'today', label: 'Today', Icon: TodayIcon },
  { id: 'ask', label: 'Ask', Icon: AskIcon },
  { id: 'photos', label: 'Photos', Icon: PhotosIcon },
  { id: 'threads', label: 'Threads', Icon: ThreadsIcon },
  { id: 'loose_ends', label: 'Loose ends', Icon: LooseEndsIcon },
  { id: 'settings', label: 'Settings', Icon: SettingsIcon },
];

export default function App() {
  const [vault, setVault] = useState<VaultState>(() => createEmptyVault());
  const [loaded, setLoaded] = useState(false);
  const [storageError, setStorageError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [activeTab, setActiveTab] = useState<TabId>(() => {
    try {
      const saved = localStorage.getItem(TAB_PREF_KEY) as TabId | null;
      return NAV_ITEMS.some((n) => n.id === saved) ? (saved as TabId) : 'today';
    } catch {
      return 'today';
    }
  });
  const [nightMode, setNightMode] = useState<boolean>(() => {
    try {
      return localStorage.getItem(THEME_PREF_KEY) === '1';
    } catch {
      return false;
    }
  });
  const [showAddModal, setShowAddModal] = useState(false);
  const [selectedEventId, setSelectedEventId] = useState<string | null>(null);
  const noticeTimerRef = useRef<number | null>(null);

  const flashNotice = useCallback((msg: string) => {
    setNotice(msg);
    if (noticeTimerRef.current) window.clearTimeout(noticeTimerRef.current);
    noticeTimerRef.current = window.setTimeout(() => setNotice(null), 4000);
  }, []);

  useEffect(() => {
    return () => {
      if (noticeTimerRef.current) window.clearTimeout(noticeTimerRef.current);
    };
  }, []);

  // Load real vault state from IndexedDB once on mount
  useEffect(() => {
    let active = true;
    loadVaultFromDb().then(({ state, error }) => {
      if (!active) return;
      setVault(state);
      if (error) setStorageError(`Could not read IndexedDB: ${error}`);
      setLoaded(true);
    });
    return () => {
      active = false;
    };
  }, []);

  // Apply Day raw silk (default) vs Night deep indigo theme
  useEffect(() => {
    const root = document.documentElement;
    if (nightMode) {
      root.classList.add('dark');
    } else {
      root.classList.remove('dark');
    }
    try {
      localStorage.setItem(THEME_PREF_KEY, nightMode ? '1' : '0');
    } catch {
      // UI preference only
    }
  }, [nightMode]);

  // Persist active tab preference
  useEffect(() => {
    try {
      localStorage.setItem(TAB_PREF_KEY, activeTab);
    } catch {
      // UI preference only
    }
  }, [activeTab]);

  // Persist every change to IndexedDB and surface any failure explicitly
  const persistVault = useCallback(async (next: VaultState) => {
    const outcome = await saveVaultToDb(next);
    if (!outcome.ok) {
      setStorageError(outcome.error ?? 'Failed to save your change to IndexedDB.');
      return false;
    }
    return true;
  }, []);

  // Sync vault draft / edits only after initial load completes
  useEffect(() => {
    if (!loaded) return;
    void saveVaultToDb(vault).then((outcome) => {
      if (!outcome.ok) {
        setStorageError(outcome.error ?? 'IndexedDB save failed.');
      }
    });
  }, [vault, loaded]);

  async function handleSaveNewMemory(
    event: MemoryEvent,
    newImage?: UniqueImage,
    updatedImage?: UniqueImage
  ) {
    let images = vault.images;
    if (newImage) {
      images = [newImage, ...images];
    } else if (updatedImage) {
      images = images.map((img) => (img.id === updatedImage.id ? updatedImage : img));
    }
    const next: VaultState = {
      ...vault,
      events: [event, ...vault.events],
      images,
    };
    const ok = await persistVault(next);
    if (ok) {
      setVault(next);
      flashNotice('Saved to IndexedDB.');
    }
  }

  function handleAskSubmit(question: string) {
    const result = runLocalQuery(
      question,
      vault.events,
      vault.images,
      vault.captureGaps,
      vault.faceGroups
    );
    setVault((prev) => ({
      ...prev,
      askDraft: '',
      askHistory: [result, ...prev.askHistory].slice(0, 50),
    }));
  }

  function handleForgetLast15Min() {
    const now = new Date();
    const start = new Date(now.getTime() - 15 * 60_000);
    const { next, impact } = deleteByTimeRange(vault, start.toISOString(), now.toISOString());
    const removedImageIds = vault.images
      .filter((img) => !next.images.some((kept) => kept.id === img.id))
      .map((img) => img.id);

    for (const id of removedImageIds) {
      void deleteImageBlob(id);
    }

    const gap: CaptureGap = {
      id: `gap-${Date.now()}`,
      startTime: start.toISOString(),
      endTime: now.toISOString(),
      reason: 'user_paused',
      label: 'Forgot last 15 minutes',
    };

    setVault({
      ...next,
      captureGaps: [gap, ...next.captureGaps],
    });
    flashNotice(
      `Removed ${impact.eventsRemoved} event${impact.eventsRemoved === 1 ? '' : 's'} and ${impact.imagesRemoved} image${impact.imagesRemoved === 1 ? '' : 's'}.`
    );
  }

  function handleDeleteEvent(eventId: string) {
    const { next, impact } = cascadeDeleteEvents(vault, new Set([eventId]));
    const removedImageIds = vault.images
      .filter((img) => !next.images.some((kept) => kept.id === img.id))
      .map((img) => img.id);
    for (const id of removedImageIds) {
      void deleteImageBlob(id);
    }
    setVault(next);
    flashNotice(
      `Deleted record (${impact.eventsRemoved} event, ${impact.imagesRemoved} image removed).`
    );
  }

  function handleToggleHeirloom(eventId: string) {
    setVault((prev) => ({
      ...prev,
      events: prev.events.map((ev) =>
        ev.id === eventId ? { ...ev, isHeirloom: !ev.isHeirloom } : ev
      ),
    }));
  }

  function handleToggleLooseEnd(eventId: string) {
    setVault((prev) => ({
      ...prev,
      events: prev.events.map((ev) =>
        ev.id === eventId
          ? {
              ...ev,
              unfinished: ev.unfinished
                ? undefined
                : { state: 'draft', progressLabel: 'Saved to loose ends' },
            }
          : ev
      ),
    }));
  }

  function handleResolveLooseEnd(eventId: string) {
    setVault((prev) => ({
      ...prev,
      events: prev.events.map((ev) =>
        ev.id === eventId ? { ...ev, unfinished: undefined } : ev
      ),
    }));
    flashNotice('Loose end marked finished.');
  }

  function handleApplyCorrection(event: MemoryEvent, targetType: ContentType, targetFolder: string) {
    const newRule: CorrectionRule = {
      id: `rule-${Date.now()}`,
      createdAt: new Date().toISOString(),
      matchApp: event.app,
      matchFromType: event.contentType,
      targetType,
      targetFolder: targetFolder || undefined,
      appliedCount: 1,
    };
    setVault((prev) => {
      const rules = [newRule, ...prev.correctionRules];
      const events = prev.events.map((ev) => {
        if (ev.id === event.id) {
          return {
            ...ev,
            contentType: targetType,
            folder: targetFolder || ev.folder,
            needsReview: false,
            layerProvenance: [
              ...ev.layerProvenance.filter((p) => p.layer !== 'Layer 9 · User Learning'),
              {
                layer: 'Layer 9 · User Learning',
                label: targetType,
                confidence: 1,
                modelVersion: ENGINE_MODEL_VERSION,
              },
            ],
          };
        }
        return applyCorrectionRules(ev, [newRule]).event;
      });
      return { ...prev, correctionRules: rules, events };
    });
    flashNotice(`Saved rule for ${event.app} items.`);
  }

  async function handleEraseVault() {
    const outcome = await clearEntireDb();
    if (!outcome.ok) {
      setStorageError(outcome.error ?? 'Failed to erase IndexedDB.');
      return;
    }
    setVault(createEmptyVault());
    flashNotice('All stored records erased.');
  }

  function handleSelectLogoStudy(study: LogoStudy) {
    setVault((prev) => ({ ...prev, logoStudy: study }));
  }

  const selectedEvent = selectedEventId
    ? vault.events.find((e) => e.id === selectedEventId)
    : undefined;
  const selectedImage = selectedEvent?.imageId
    ? vault.images.find((i) => i.id === selectedEvent.imageId)
    : undefined;
  const looseEndCount = vault.events.filter((e) => Boolean(e.unfinished)).length;

  return (
    <div className="min-h-screen flex flex-col lg:flex-row">
      {/* Desktop sidebar — quiet raw silk / indigo frame */}
      <aside className="hidden lg:flex lg:flex-col lg:w-64 lg:shrink-0 lg:sticky lg:top-0 lg:h-screen border-r border-dashed border-[var(--stitch)] bg-[var(--cloth-surface)] px-5 py-6 justify-between">
        <div className="space-y-8">
          <div className="flex items-center gap-3">
            <RemembranceStringLogo
              study={vault.logoStudy}
              size={40}
              knockoutColor="var(--cloth-surface)"
            />
            <div>
              <div className="font-display text-2xl leading-none text-[var(--cloth-ink)]">Mnemora</div>
              <div className="text-xs text-[var(--cloth-ink-muted)] mt-1">Loom preview · offline</div>
            </div>
          </div>

          <nav className="space-y-1" aria-label="Primary navigation">
            {NAV_ITEMS.map(({ id, label, Icon }) => {
              const active = activeTab === id;
              return (
                <button
                  key={id}
                  type="button"
                  onClick={() => setActiveTab(id)}
                  aria-current={active ? 'page' : undefined}
                  className={`w-full flex items-center justify-between px-3 py-2.5 text-sm transition-colors ${
                    active
                      ? 'bg-[var(--cloth-raised)] text-[var(--madder)] font-medium border-l-2 border-[var(--madder)]'
                      : 'text-[var(--cloth-ink-soft)] hover:text-[var(--cloth-ink)] hover:bg-[var(--cloth-raised)]/50'
                  }`}
                >
                  <span className="flex items-center gap-3">
                    <Icon className="w-[18px] h-[18px]" />
                    <span>{label}</span>
                  </span>
                  {id === 'loose_ends' && looseEndCount > 0 && (
                    <span className="text-xs text-[var(--madder)]">{looseEndCount}</span>
                  )}
                </button>
              );
            })}
          </nav>
        </div>

        <div className="space-y-3 pt-5 loom-stitch-top">
          <button
            type="button"
            onClick={() => setShowAddModal(true)}
            className="w-full bg-[var(--madder)] text-[#E9ECE6] py-2.5 text-sm font-medium hover:opacity-90 transition-opacity"
          >
            Add real memory
          </button>
          <button
            type="button"
            onClick={() => setNightMode((v) => !v)}
            className="w-full border border-[var(--cloth-ink-muted)] py-2 text-xs text-[var(--cloth-ink-soft)] hover:text-[var(--cloth-ink)]"
          >
            {nightMode ? 'Day silk (#E4E7E4)' : 'Night indigo (#222E57)'}
          </button>
        </div>
      </aside>

      {/* Mobile non-sticky top brand bar */}
      <div className="lg:hidden flex items-center justify-between px-4 py-3 border-b border-dashed border-[var(--stitch)] bg-[var(--cloth-surface)]">
        <div className="flex items-center gap-2.5">
          <RemembranceStringLogo
            study={vault.logoStudy}
            size={32}
            knockoutColor="var(--cloth-surface)"
          />
          <span className="font-display text-xl text-[var(--cloth-ink)]">Mnemora</span>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => setNightMode((v) => !v)}
            className="border border-[var(--stitch)] px-2.5 py-1 text-xs text-[var(--cloth-ink-soft)]"
          >
            {nightMode ? 'Day' : 'Night'}
          </button>
          <button
            type="button"
            onClick={() => setShowAddModal(true)}
            className="bg-[var(--madder)] text-[#E9ECE6] px-3 py-1 text-xs font-medium"
          >
            Add
          </button>
        </div>
      </div>

      {/* Main cloth workspace — all views stay mounted so state never drops */}
      <main className="flex-1 px-4 sm:px-8 lg:px-12 py-6 sm:py-9 pb-24 lg:pb-12 max-w-6xl w-full mx-auto space-y-5">
        {storageError && (
          <div
            role="alert"
            className="border border-[var(--madder)] bg-[var(--madder-wash)] px-4 py-3 flex items-start justify-between gap-4 text-sm text-[var(--madder)]"
          >
            <span>Storage error: {storageError}</span>
            <button
              type="button"
              onClick={() => setStorageError(null)}
              className="text-xs underline shrink-0"
            >
              Dismiss
            </button>
          </div>
        )}

        {notice && (
          <div
            role="status"
            className="border-l-4 border-[var(--verdigris)] bg-[var(--verdigris-wash)] px-4 py-2 text-sm text-[var(--cloth-ink)]"
          >
            {notice}
          </div>
        )}

        <div className={activeTab === 'today' ? '' : 'hidden'}>
          <TodayClothView
            events={vault.events}
            gaps={vault.captureGaps}
            onOpenEvent={(ev) => setSelectedEventId(ev.id)}
            onForgetLast15Min={handleForgetLast15Min}
            onOpenAddDialog={() => setShowAddModal(true)}
            onGoToSettings={() => setActiveTab('settings')}
          />
        </div>

        <div className={activeTab === 'ask' ? '' : 'hidden'}>
          <LoomAskView
            draft={vault.askDraft}
            history={vault.askHistory}
            onDraftChange={(text) => setVault((prev) => ({ ...prev, askDraft: text }))}
            onSubmitQuestion={handleAskSubmit}
            onOpenEvent={(ev) => setSelectedEventId(ev.id)}
            onClearHistory={() => setVault((prev) => ({ ...prev, askHistory: [] }))}
          />
        </div>

        <div className={activeTab === 'photos' ? '' : 'hidden'}>
          <LoomPhotosView
            images={vault.images}
            events={vault.events}
            onOpenEvent={(ev) => setSelectedEventId(ev.id)}
            onOpenAddDialog={() => setShowAddModal(true)}
          />
        </div>

        <div className={activeTab === 'threads' ? '' : 'hidden'}>
          <LoomThreadsView
            events={vault.events}
            images={vault.images}
            faceGroups={vault.faceGroups}
            onOpenEvent={(ev) => setSelectedEventId(ev.id)}
          />
        </div>

        <div className={activeTab === 'loose_ends' ? '' : 'hidden'}>
          <LoomLooseEndsView
            events={vault.events}
            onOpenEvent={(ev) => setSelectedEventId(ev.id)}
            onResolveLooseEnd={handleResolveLooseEnd}
          />
        </div>

        <div className={activeTab === 'settings' ? '' : 'hidden'}>
          <LoomSettingsView
            vault={vault}
            nightMode={nightMode}
            onToggleNightMode={() => setNightMode((v) => !v)}
            onSelectLogoStudy={handleSelectLogoStudy}
            onForgetLast15Min={handleForgetLast15Min}
            onEraseVault={() => void handleEraseVault()}
            onRestoreBackup={(parsed) => {
              setVault({ ...createEmptyVault(), ...parsed });
              flashNotice(`Restored ${parsed.events.length} record${parsed.events.length === 1 ? '' : 's'}.`);
            }}
            onReportError={(msg) => setStorageError(msg)}
          />
        </div>
      </main>

      {/* Mobile bottom bar (slim <= 62px height, never blocks main view) */}
      <nav
        aria-label="Mobile navigation"
        className="lg:hidden fixed bottom-0 left-0 right-0 z-40 bg-[var(--cloth-surface)] border-t border-dashed border-[var(--stitch)] grid grid-cols-6"
      >
        {NAV_ITEMS.map(({ id, label, Icon }) => {
          const active = activeTab === id;
          const shortLabel = id === 'loose_ends' ? 'Loose' : label;
          return (
            <button
              key={id}
              type="button"
              onClick={() => setActiveTab(id)}
              aria-current={active ? 'page' : undefined}
              className={`flex flex-col items-center justify-center py-2 px-1 text-[11px] leading-tight ${
                active ? 'text-[var(--madder)] font-medium' : 'text-[var(--cloth-ink-soft)]'
              }`}
            >
              <Icon className="w-4 h-4 mb-0.5" />
              <span className="truncate max-w-full">{shortLabel}</span>
            </button>
          );
        })}
      </nav>

      {showAddModal && (
        <AddMemoryModal
          existingImages={vault.images}
          correctionRules={vault.correctionRules}
          onClose={() => setShowAddModal(false)}
          onSave={handleSaveNewMemory}
        />
      )}

      {selectedEvent && (
        <LoomDetailModal
          event={selectedEvent}
          image={selectedImage}
          allEvents={vault.events}
          onClose={() => setSelectedEventId(null)}
          onToggleHeirloom={handleToggleHeirloom}
          onToggleLooseEnd={handleToggleLooseEnd}
          onApplyCorrection={handleApplyCorrection}
          onDelete={handleDeleteEvent}
        />
      )}
    </div>
  );
}
