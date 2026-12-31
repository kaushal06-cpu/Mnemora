import { useEffect, useMemo, useState } from 'react';
import {
  Clock,
  Compass,
  Images,
  Layers,
  Menu,
  MessageCircleQuestion,
  Moon,
  Network,
  Pause,
  Play,
  Plus,
  Shield,
  Sun,
  TriangleAlert,
  X,
} from 'lucide-react';
import { AskView } from './components/AskView';
import { GraphView } from './components/GraphView';
import { LibraryView } from './components/LibraryView';
import { MemoryDetailModal } from './components/MemoryDetailModal';
import { MemoryKnotLogo } from './components/MemoryKnotLogo';
import { NowView } from './components/NowView';
import { OnboardingModal } from './components/OnboardingModal';
import { PlanLogoView } from './components/PlanLogoView';
import { PrivacyView } from './components/PrivacyView';
import { ReviewView } from './components/ReviewView';
import { SaveMemoryModal } from './components/SaveMemoryModal';
import { TimelineView } from './components/TimelineView';
import { applyCorrectionRules, ENGINE_MODEL_VERSION } from './lib/hashAndClassify';
import { createSeedVault } from './lib/seedData';
import {
  cascadeDeleteEvents,
  deleteByApp,
  deleteBySite,
  deleteByTimeRange,
  loadVault,
  saveVault,
} from './lib/storage';
import type {
  AppName,
  ContentType,
  CorrectionRule,
  LogoVariant,
  MemoryEvent,
  RetentionPolicy,
  UniqueImage,
  VaultState,
} from './lib/types';

type TabKey = 'now' | 'timeline' | 'ask' | 'library' | 'graph' | 'review' | 'privacy' | 'plan';

const THEME_KEY = 'mnemora_theme_v1';

export default function App() {
  const [vault, setVault] = useState<VaultState>(() => {
    const existing = loadVault();
    const params = new URLSearchParams(window.location.search);
    const autoStart = params.get('autostart') === '1';
    if (existing) {
      return autoStart ? { ...existing, onboardingComplete: true } : existing;
    }
    const seed = createSeedVault();
    return autoStart ? { ...seed, onboardingComplete: true } : seed;
  });

  const [isDark, setIsDark] = useState<boolean>(() => {
    const saved = localStorage.getItem(THEME_KEY);
    return saved ? saved === 'dark' : true;
  });

  const [activeTab, setActiveTab] = useState<TabKey>('now');
  const [saveModalOpen, setSaveModalOpen] = useState(false);
  const [selectedEventId, setSelectedEventId] = useState<string | null>(null);
  const [graphCenterId, setGraphCenterId] = useState<string | undefined>(undefined);
  const [askInitialQuestion, setAskInitialQuestion] = useState<string | undefined>(undefined);
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);

  useEffect(() => {
    document.documentElement.classList.toggle('dark', isDark);
    localStorage.setItem(THEME_KEY, isDark ? 'dark' : 'light');
  }, [isDark]);

  useEffect(() => {
    saveVault(vault);
  }, [vault]);

  const selectedEvent = useMemo(
    () => (selectedEventId ? vault.events.find((e) => e.id === selectedEventId) ?? null : null),
    [selectedEventId, vault.events]
  );

  const unsureCount = useMemo(() => {
    const lowConf = vault.events.filter((e) => e.needsReview).length;
    const unsureFaces = vault.faceGroups.filter((f) => f.unsure || !f.confirmed).length;
    const pendingCats = vault.proposedCategories.filter((c) => c.status === 'pending').length;
    return lowConf + unsureFaces + pendingCats;
  }, [vault.events, vault.faceGroups, vault.proposedCategories]);

  function handleToggleCapture() {
    setVault((prev) => {
      const nowIso = new Date().toISOString();
      if (prev.capturing) {
        return { ...prev, capturing: false, lastPausedAt: nowIso };
      }
      const nextGaps = [...prev.captureGaps];
      if (prev.lastPausedAt) {
        const diffMs = new Date(nowIso).getTime() - new Date(prev.lastPausedAt).getTime();
        const mins = Math.max(1, Math.round(diffMs / 60_000));
        nextGaps.unshift({
          id: `gap-${Date.now()}`,
          startTime: prev.lastPausedAt,
          endTime: nowIso,
          reason: 'user_paused',
          label: `Paused manually (${mins} min)`,
        });
      }
      return { ...prev, capturing: true, lastPausedAt: undefined, captureGaps: nextGaps };
    });
  }

  function handleSaveMemory(
    rawEvent: MemoryEvent,
    newImage?: UniqueImage,
    existingImageIdToAppend?: string
  ) {
    setVault((prev) => {
      const { event: learnedEvent, matchedRuleIds } = applyCorrectionRules(
        rawEvent,
        prev.correctionRules
      );
      const nextImages = [...prev.images];
      if (newImage) {
        nextImages.unshift(newImage);
      } else if (existingImageIdToAppend) {
        const idx = nextImages.findIndex((i) => i.id === existingImageIdToAppend);
        if (idx >= 0) {
          nextImages[idx] = {
            ...nextImages[idx],
            sightingIds: [...nextImages[idx].sightingIds, learnedEvent.id],
          };
        }
      }
      const nextRules = prev.correctionRules.map((r) =>
        matchedRuleIds.includes(r.id) ? { ...r, appliedCount: r.appliedCount + 1 } : r
      );
      return {
        ...prev,
        events: [learnedEvent, ...prev.events],
        images: nextImages,
        correctionRules: nextRules,
      };
    });
  }

  function handleDeleteEvent(eventId: string) {
    setVault((prev) => cascadeDeleteEvents(prev, new Set([eventId])).next);
  }

  function handleCorrectEvent(event: MemoryEvent, newType: ContentType, newFolder: string) {
    setVault((prev) => {
      const keyword = event.tags.find((t) => t.length >= 4);
      const newRule: CorrectionRule = {
        id: `rule-${Date.now()}`,
        createdAt: new Date().toISOString(),
        matchApp: event.app,
        matchKeyword: keyword,
        matchFromType: event.contentType,
        targetType: newType,
        targetFolder: newFolder || undefined,
        appliedCount: 1,
      };

      const rules = [newRule, ...prev.correctionRules];
      let extraApplied = 0;

      const updatedEvents = prev.events.map((ev) => {
        if (ev.id === event.id) {
          return {
            ...ev,
            contentType: newType,
            folder: newFolder || ev.folder,
            needsReview: false,
            confidence: Math.max(ev.confidence, 0.96),
            layerProvenance: [
              ...ev.layerProvenance.filter((p) => p.layer !== 'Layer 9 · User Learning'),
              {
                layer: 'Layer 9 · User Learning',
                label: `Corrected to ${newType}`,
                confidence: 1,
                modelVersion: ENGINE_MODEL_VERSION,
              },
            ],
          };
        }
        const { event: after, matchedRuleIds } = applyCorrectionRules(ev, [newRule]);
        if (matchedRuleIds.length > 0) {
          extraApplied++;
          return after;
        }
        return ev;
      });

      rules[0] = { ...rules[0], appliedCount: 1 + extraApplied };

      return { ...prev, events: updatedEvents, correctionRules: rules };
    });
  }

  function handleNameFaceGroup(groupId: string, label: string) {
    setVault((prev) => ({
      ...prev,
      faceGroups: prev.faceGroups.map((fg) =>
        fg.id === groupId ? { ...fg, label, confirmed: true, unsure: false } : fg
      ),
      events: prev.events.map((ev) =>
        ev.faceGroupIds.includes(groupId)
          ? { ...ev, needsReview: false, confidence: Math.max(ev.confidence, 0.92) }
          : ev
      ),
    }));
  }

  function handleDecideCategory(categoryId: string, status: 'accepted' | 'dismissed') {
    setVault((prev) => {
      const cat = prev.proposedCategories.find((c) => c.id === categoryId);
      const nextCats = prev.proposedCategories.map((c) =>
        c.id === categoryId ? { ...c, status } : c
      );
      if (!cat || status !== 'accepted') {
        return { ...prev, proposedCategories: nextCats };
      }
      const nextEvents = prev.events.map((ev) =>
        cat.eventIds.includes(ev.id)
          ? { ...ev, categoryPath: cat.path, needsReview: false, confidence: Math.max(ev.confidence, 0.92) }
          : ev
      );
      return { ...prev, proposedCategories: nextCats, events: nextEvents };
    });
  }

  const navItems: { key: TabKey; label: string; icon: typeof Compass; badge?: number }[] = [
    { key: 'now', label: 'Now', icon: Compass },
    { key: 'timeline', label: 'Timeline', icon: Clock },
    { key: 'ask', label: 'Ask', icon: MessageCircleQuestion },
    { key: 'library', label: 'Library', icon: Images },
    { key: 'graph', label: 'Graph', icon: Network },
    { key: 'review', label: 'Review', icon: TriangleAlert, badge: unsureCount || undefined },
    { key: 'privacy', label: 'Privacy', icon: Shield },
    { key: 'plan', label: 'Plan & Logo', icon: Layers },
  ];

  const mobileTabs = navItems.slice(0, 5);

  return (
    <div className="min-h-screen bg-[var(--bg)] text-[var(--text)] flex flex-col lg:flex-row">
      {/* Desktop Sidebar */}
      <aside className="hidden lg:flex lg:flex-col lg:w-[244px] lg:shrink-0 border-r border-[var(--border)] bg-[var(--bg-subtle)]/60 sticky top-0 h-screen p-5 justify-between">
        <div className="space-y-8">
          <button
            type="button"
            onClick={() => setActiveTab('now')}
            className="flex items-center gap-3 text-left focus-visible:outline-none whitespace-nowrap"
          >
            <MemoryKnotLogo variant={vault.logoVariant} size={34} />
            <span className="font-display text-lg font-semibold tracking-tight text-[var(--text)]">
              Mnemora
            </span>
          </button>

          <nav aria-label="Main navigation" className="space-y-1">
            {navItems.map((item) => {
              const Icon = item.icon;
              const active = activeTab === item.key;
              return (
                <button
                  key={item.key}
                  type="button"
                  onClick={() => setActiveTab(item.key)}
                  aria-current={active ? 'page' : undefined}
                  className={`w-full flex items-center justify-between gap-2 rounded-xl px-3.5 py-2.5 text-sm font-medium transition-colors whitespace-nowrap ${
                    active
                      ? 'bg-[var(--violet-soft)] text-[var(--violet)]'
                      : 'text-[var(--text-secondary)] hover:bg-[var(--surface)] hover:text-[var(--text)]'
                  }`}
                >
                  <span className="flex items-center gap-3">
                    <Icon className="h-4 w-4 shrink-0" />
                    <span>{item.label}</span>
                  </span>
                  {item.badge !== undefined && (
                    <span className="font-mono tabular-nums text-xs text-[var(--gold)]">
                      {item.badge}
                    </span>
                  )}
                </button>
              );
            })}
          </nav>
        </div>

        <div className="space-y-2.5 pt-4 border-t border-[var(--border)]">
          <button
            type="button"
            onClick={handleToggleCapture}
            className="w-full flex items-center justify-between rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3.5 py-2 text-xs font-medium text-[var(--text)] hover:border-[var(--border-strong)] transition-colors"
          >
            <span className="flex items-center gap-2">
              {vault.capturing ? (
                <Pause className="h-3.5 w-3.5 text-[var(--teal)]" />
              ) : (
                <Play className="h-3.5 w-3.5 text-[var(--gold)]" />
              )}
              <span>{vault.capturing ? 'Capture on' : 'Capture paused'}</span>
            </span>
            <span className="text-[var(--text-muted)]">{vault.capturing ? 'Pause' : 'Resume'}</span>
          </button>

          <button
            type="button"
            onClick={() => setIsDark((d) => !d)}
            className="w-full flex items-center justify-between rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3.5 py-2 text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--text)] transition-colors"
          >
            <span className="flex items-center gap-2">
              {isDark ? <Sun className="h-3.5 w-3.5" /> : <Moon className="h-3.5 w-3.5" />}
              <span>{isDark ? 'Light theme' : 'Dark theme'}</span>
            </span>
          </button>
        </div>
      </aside>

      {/* Main workspace column */}
      <div className="flex-1 min-w-0 flex flex-col">
        {/* Top Bar (minimal 3-zone contract, <=56px on mobile) */}
        <header className="sticky top-0 z-30 h-14 lg:h-16 px-4 sm:px-6 lg:px-10 border-b border-[var(--border)] mn-glass flex items-center justify-between gap-4">
          <div className="flex items-center gap-3 min-w-0">
            <button
              type="button"
              onClick={() => setMobileMenuOpen(true)}
              aria-label="Open navigation menu"
              className="lg:hidden h-9 w-9 rounded-xl border border-[var(--border)] flex items-center justify-center text-[var(--text)] shrink-0"
            >
              <Menu className="h-4 w-4" />
            </button>
            <div className="flex items-center gap-2.5 lg:hidden">
              <MemoryKnotLogo variant={vault.logoVariant} size={26} />
              <span className="font-display text-base font-semibold text-[var(--text)] whitespace-nowrap">
                Mnemora
              </span>
            </div>
            <span className="hidden lg:inline text-sm text-[var(--text-muted)] truncate">
              Private local memory · {vault.capturing ? 'Active' : 'Paused'}
            </span>
          </div>

          <button
            type="button"
            onClick={() => setSaveModalOpen(true)}
            className="inline-flex items-center gap-1.5 rounded-xl bg-[var(--violet)] px-3.5 sm:px-4 py-2 text-xs sm:text-sm font-medium text-white hover:opacity-95 transition-opacity whitespace-nowrap shrink-0"
          >
            <Plus className="h-4 w-4" />
            Save memory
          </button>
        </header>

        {/* Main view viewport */}
        <main className="flex-1 w-full max-w-6xl mx-auto px-4 sm:px-6 lg:px-10 py-6 lg:py-8 pb-24 lg:pb-12">
          {activeTab === 'now' && (
            <NowView
              events={vault.events}
              images={vault.images}
              capturing={vault.capturing}
              unsureCount={unsureCount}
              sampleDataActive={vault.sampleDataActive}
              onToggleCapture={handleToggleCapture}
              onOpenEvent={(ev) => setSelectedEventId(ev.id)}
              onQuickAsk={(q) => {
                setAskInitialQuestion(q);
                setActiveTab('ask');
              }}
              onGoToReview={() => setActiveTab('review')}
            />
          )}

          {activeTab === 'timeline' && (
            <TimelineView
              events={vault.events}
              gaps={vault.captureGaps}
              onOpenEvent={(ev) => setSelectedEventId(ev.id)}
            />
          )}

          {activeTab === 'ask' && (
            <AskView
              events={vault.events}
              images={vault.images}
              gaps={vault.captureGaps}
              faceGroups={vault.faceGroups}
              cloudSynthesisEnabled={vault.cloudSynthesisEnabled}
              initialQuestion={askInitialQuestion}
              onClearInitialQuestion={() => setAskInitialQuestion(undefined)}
              onToggleCloudSynthesis={() =>
                setVault((prev) => ({
                  ...prev,
                  cloudSynthesisEnabled: !prev.cloudSynthesisEnabled,
                }))
              }
              onOpenEvent={(ev) => setSelectedEventId(ev.id)}
            />
          )}

          {activeTab === 'library' && (
            <LibraryView
              events={vault.events}
              images={vault.images}
              onOpenEvent={(ev) => setSelectedEventId(ev.id)}
              onOpenImport={() => setSaveModalOpen(true)}
            />
          )}

          {activeTab === 'graph' && (
            <GraphView
              events={vault.events}
              images={vault.images}
              faceGroups={vault.faceGroups}
              initialCenterEventId={graphCenterId}
              onOpenEvent={(ev) => setSelectedEventId(ev.id)}
            />
          )}

          {activeTab === 'review' && (
            <ReviewView
              events={vault.events}
              faceGroups={vault.faceGroups}
              proposedCategories={vault.proposedCategories}
              correctionRules={vault.correctionRules}
              onConfirmEventType={(ev, targetType) =>
                handleCorrectEvent(ev, targetType, ev.folder ?? '')
              }
              onNameFaceGroup={handleNameFaceGroup}
              onDecideCategory={handleDecideCategory}
              onOpenEvent={(ev) => setSelectedEventId(ev.id)}
            />
          )}

          {activeTab === 'privacy' && (
            <PrivacyView
              vault={vault}
              onToggleCapture={handleToggleCapture}
              onToggleAppLock={() =>
                setVault((prev) => ({ ...prev, appLockEnabled: !prev.appLockEnabled }))
              }
              onChangeRetention={(policy: RetentionPolicy) =>
                setVault((prev) => ({ ...prev, retentionDays: policy }))
              }
              onChangeStorageLimit={(mb: number) =>
                setVault((prev) => ({ ...prev, storageLimitMb: mb }))
              }
              onAddExclusion={(pattern, kind) =>
                setVault((prev) => ({
                  ...prev,
                  exclusions: [
                    ...prev.exclusions,
                    {
                      id: `ex-${Date.now()}`,
                      kind,
                      pattern,
                      category: 'custom',
                      lockedDefault: false,
                      enabled: true,
                    },
                  ],
                }))
              }
              onToggleExclusion={(id) =>
                setVault((prev) => ({
                  ...prev,
                  exclusions: prev.exclusions.map((r) =>
                    r.id === id && !r.lockedDefault ? { ...r, enabled: !r.enabled } : r
                  ),
                }))
              }
              onDeleteByApp={(app: AppName) => {
                const res = deleteByApp(vault, app);
                setVault(res.next);
                return res.impact.eventsRemoved;
              }}
              onDeleteBySite={(site: string) => {
                const res = deleteBySite(vault, site);
                setVault(res.next);
                return res.impact.eventsRemoved;
              }}
              onDeleteOlderThan={(days: number) => {
                const cutoff = new Date(Date.now() - days * 86400_000).toISOString();
                const res = deleteByTimeRange(vault, '1970-01-01T00:00:00.000Z', cutoff);
                setVault(res.next);
                return res.impact.eventsRemoved;
              }}
              onClearAll={() =>
                setVault((prev) => ({
                  ...prev,
                  events: [],
                  images: [],
                  faceGroups: [],
                  proposedCategories: [],
                  correctionRules: [],
                  captureGaps: [],
                  sampleDataActive: false,
                }))
              }
              onResetSample={() => {
                const seed = createSeedVault();
                setVault({ ...seed, onboardingComplete: true, logoVariant: vault.logoVariant });
              }}
              onReopenOnboarding={() =>
                setVault((prev) => ({ ...prev, onboardingComplete: false }))
              }
            />
          )}

          {activeTab === 'plan' && (
            <PlanLogoView
              logoVariant={vault.logoVariant}
              onSelectLogo={(variant: LogoVariant) =>
                setVault((prev) => ({ ...prev, logoVariant: variant }))
              }
            />
          )}
        </main>
      </div>

      {/* Mobile Bottom Navigation Bar (56px, combined with 56px header = 112px / 844px = 13.3% <= 15% cap) */}
      <nav
        aria-label="Mobile navigation"
        className="lg:hidden fixed bottom-0 left-0 right-0 z-30 h-14 mn-glass border-t border-[var(--border)] grid grid-cols-5 items-center px-1"
      >
        {mobileTabs.map((item) => {
          const Icon = item.icon;
          const active = activeTab === item.key;
          return (
            <button
              key={item.key}
              type="button"
              onClick={() => setActiveTab(item.key)}
              aria-current={active ? 'page' : undefined}
              className={`flex flex-col items-center justify-center gap-0.5 h-full text-[10px] font-medium transition-colors ${
                active ? 'text-[var(--violet)]' : 'text-[var(--text-muted)]'
              }`}
            >
              <Icon className="h-[18px] w-[18px]" />
              <span>{item.label}</span>
            </button>
          );
        })}
      </nav>

      {/* Mobile Secondary Drawer */}
      {mobileMenuOpen && (
        <div
          className="lg:hidden fixed inset-0 z-50 bg-black/60 backdrop-blur-sm flex"
          role="dialog"
          aria-modal="true"
          aria-label="More navigation options"
        >
          <div className="w-72 max-w-[82vw] bg-[var(--surface)] border-r border-[var(--border)] h-full p-5 flex flex-col justify-between">
            <div className="space-y-6">
              <div className="flex items-center justify-between">
                <div className="flex items-center gap-2.5">
                  <MemoryKnotLogo variant={vault.logoVariant} size={28} />
                  <span className="font-display text-base font-semibold">Mnemora</span>
                </div>
                <button
                  type="button"
                  onClick={() => setMobileMenuOpen(false)}
                  aria-label="Close navigation menu"
                  className="h-9 w-9 rounded-xl border border-[var(--border)] flex items-center justify-center"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>
              <div className="space-y-1">
                {navItems.map((item) => {
                  const Icon = item.icon;
                  const active = activeTab === item.key;
                  return (
                    <button
                      key={item.key}
                      type="button"
                      onClick={() => {
                        setActiveTab(item.key);
                        setMobileMenuOpen(false);
                      }}
                      className={`w-full flex items-center justify-between rounded-xl px-3.5 py-2.5 text-sm font-medium ${
                        active ? 'bg-[var(--violet-soft)] text-[var(--violet)]' : 'text-[var(--text-secondary)]'
                      }`}
                    >
                      <span className="flex items-center gap-3">
                        <Icon className="h-4 w-4" />
                        <span>{item.label}</span>
                      </span>
                      {item.badge !== undefined && (
                        <span className="font-mono tabular-nums text-xs text-[var(--gold)]">
                          {item.badge}
                        </span>
                      )}
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="space-y-2 pt-4 border-t border-[var(--border)]">
              <button
                type="button"
                onClick={handleToggleCapture}
                className="w-full rounded-xl border border-[var(--border)] px-3.5 py-2.5 text-xs font-medium text-left"
              >
                {vault.capturing ? 'Pause capture' : 'Resume capture'}
              </button>
              <button
                type="button"
                onClick={() => setIsDark((d) => !d)}
                className="w-full rounded-xl border border-[var(--border)] px-3.5 py-2.5 text-xs font-medium text-left"
              >
                Switch to {isDark ? 'light' : 'dark'} theme
              </button>
            </div>
          </div>
          <button
            type="button"
            className="flex-1"
            aria-label="Dismiss menu backdrop"
            onClick={() => setMobileMenuOpen(false)}
          />
        </div>
      )}

      {/* Modals */}
      {!vault.onboardingComplete && (
        <OnboardingModal
          permissions={vault.permissions}
          logoVariant={vault.logoVariant}
          onTogglePermission={(key) =>
            setVault((prev) => ({
              ...prev,
              permissions: { ...prev.permissions, [key]: !prev.permissions[key] },
            }))
          }
          onComplete={() => setVault((prev) => ({ ...prev, onboardingComplete: true }))}
        />
      )}

      {saveModalOpen && (
        <SaveMemoryModal
          existingImages={vault.images}
          onClose={() => setSaveModalOpen(false)}
          onSave={handleSaveMemory}
        />
      )}

      {selectedEvent && (
        <MemoryDetailModal
          event={selectedEvent}
          allEvents={vault.events}
          images={vault.images}
          onClose={() => setSelectedEventId(null)}
          onFocusGraph={(id) => {
            setGraphCenterId(id);
            setActiveTab('graph');
          }}
          onDeleteEvent={handleDeleteEvent}
          onCorrectEvent={handleCorrectEvent}
        />
      )}
    </div>
  );
}
