import { useMemo, useState } from 'react';
import { dyeForApp, patternLabelForDye, type CaptureGap, type MemoryEvent } from '../lib/types';

interface TodayClothViewProps {
  events: MemoryEvent[];
  gaps: CaptureGap[];
  onOpenEvent: (ev: MemoryEvent) => void;
  onForgetLast15Min: () => void;
  onOpenAddDialog: () => void;
  onGoToSettings: () => void;
}

function durationMin(ev: MemoryEvent): number {
  const diff = (new Date(ev.endTime).getTime() - new Date(ev.startTime).getTime()) / 60_000;
  return Math.max(2, Math.round(diff));
}

function fmtClock(iso: string): string {
  return new Date(iso).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' });
}

export function TodayClothView({
  events,
  gaps,
  onOpenEvent,
  onForgetLast15Min,
  onOpenAddDialog,
  onGoToSettings,
}: TodayClothViewProps) {
  const [plainList, setPlainList] = useState(false);

  const todayRows = useMemo(() => {
    const combined: (
      | { kind: 'event'; sortMs: number; event: MemoryEvent }
      | { kind: 'gap'; sortMs: number; gap: CaptureGap }
    )[] = [];

    for (const ev of events) {
      combined.push({ kind: 'event', sortMs: new Date(ev.startTime).getTime(), event: ev });
    }
    for (const gap of gaps) {
      combined.push({ kind: 'gap', sortMs: new Date(gap.startTime).getTime(), gap });
    }
    return combined.sort((a, b) => b.sortMs - a.sortMs);
  }, [events, gaps]);

  const dateLabel = new Date().toLocaleDateString(undefined, {
    weekday: 'long',
    day: 'numeric',
    month: 'long',
  });

  return (
    <div className="space-y-8">
      {/* Header */}
      <header className="flex flex-wrap items-end justify-between gap-4 pb-5 loom-stitch-rule">
        <div>
          <h1 className="text-3xl sm:text-4xl text-[var(--cloth-ink)] leading-tight">
            Today
          </h1>
          <p className="text-sm text-[var(--cloth-ink-muted)] mt-1">
            {dateLabel} — time runs downward; each app is a dyed thread.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-3 text-sm">
          <button
            type="button"
            onClick={() => setPlainList((v) => !v)}
            className="border-b border-[var(--cloth-ink-muted)] pb-0.5 text-[var(--cloth-ink-soft)] hover:text-[var(--cloth-ink)]"
          >
            {plainList ? 'Show woven cloth' : 'Plain list view'}
          </button>
          <button
            type="button"
            onClick={onForgetLast15Min}
            className="border-b border-[var(--madder)] pb-0.5 text-[var(--madder)] hover:opacity-80"
          >
            Forget last 15 min
          </button>
        </div>
      </header>

      {/* Dye pattern key (colour is never the only cue) */}
      <div className="flex flex-wrap items-center gap-x-5 gap-y-2 text-xs text-[var(--cloth-ink-soft)]">
        <span className="inline-flex items-center gap-2">
          <span className="inline-block w-5 h-3 thread-pattern-madder" aria-hidden="true" />
          Gallery &amp; Pinterest (diagonal weave)
        </span>
        <span className="inline-flex items-center gap-2">
          <span className="inline-block w-5 h-3 thread-pattern-woad" aria-hidden="true" />
          Chrome, Google &amp; Reddit (cross-hatch)
        </span>
        <span className="inline-flex items-center gap-2">
          <span className="inline-block w-5 h-3 thread-pattern-verdigris" aria-hidden="true" />
          Telegram, WhatsApp &amp; Notes (horizontal stitch)
        </span>
        <span className="inline-flex items-center gap-2">
          <span className="inline-block w-5 h-3 thread-pattern-weld" aria-hidden="true" />
          Other apps (vertical dash)
        </span>
        <span className="inline-flex items-center gap-2">
          <span className="inline-block w-5 h-3 loom-gap" aria-hidden="true" />
          Unwoven gap (paused)
        </span>
      </div>

      {/* Empty first launch — strictly honest, zero fake/sample rows */}
      {todayRows.length === 0 ? (
        <section className="py-10 space-y-6 max-w-2xl">
          <div className="loom-gap p-6 sm:p-8 space-y-3">
            <h2 className="text-2xl text-[var(--cloth-ink)]">Today’s cloth is unwoven</h2>
            <p className="text-[15px] leading-relaxed text-[var(--cloth-ink-soft)]">
              Mnemora ships with zero sample, demo, or placeholder data. Because a web browser cannot read other Android apps or your gallery, automatic capture requires the native Android app in the <span className="font-medium text-[var(--cloth-ink)]">android/</span> folder.
            </p>
            <p className="text-sm leading-relaxed text-[var(--cloth-ink-muted)]">
              To test how your real cloth weaves in this preview right now, record a real note, link, or image below — it saves directly to your browser’s IndexedDB and persists across tab switches and reloads.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-4">
            <button
              type="button"
              onClick={onOpenAddDialog}
              className="bg-[var(--madder)] text-[#E9ECE6] px-5 py-2.5 text-sm font-medium hover:opacity-90 transition-opacity"
            >
              Add a real memory
            </button>
            <button
              type="button"
              onClick={onGoToSettings}
              className="border border-[var(--cloth-ink-muted)] px-5 py-2.5 text-sm text-[var(--cloth-ink)] hover:border-[var(--cloth-ink)]"
            >
              Open Android setup &amp; logo studies
            </button>
          </div>
        </section>
      ) : plainList ? (
        <div className="divide-y divide-[var(--stitch-soft)]">
          {todayRows.map((entry) =>
            entry.kind === 'gap' ? (
              <div key={entry.gap.id} className="py-3.5 text-sm text-[var(--cloth-ink-muted)]">
                Unwoven gap — {entry.gap.label} ({fmtClock(entry.gap.startTime)}–{fmtClock(entry.gap.endTime)})
              </div>
            ) : (
              <button
                key={entry.event.id}
                type="button"
                onClick={() => onOpenEvent(entry.event)}
                className="w-full py-3.5 text-left flex flex-wrap items-baseline justify-between gap-2 hover:bg-[var(--cloth-surface)]/50 px-2 transition-colors"
              >
                <div>
                  <span className="text-base font-medium text-[var(--cloth-ink)]">{entry.event.screenTitle}</span>
                  <span className="text-sm text-[var(--cloth-ink-muted)] ml-2">
                    {entry.event.app}
                    {entry.event.isHeirloom ? ' · Heirloom' : ''}
                    {entry.event.sourceOrigin === 'imported' ? ' · imported' : ''}
                  </span>
                </div>
                <span className="text-xs text-[var(--cloth-ink-muted)]">
                  {fmtClock(entry.event.startTime)}
                </span>
              </button>
            )
          )}
        </div>
      ) : (
        <div className="space-y-2.5 max-w-3xl">
          {todayRows.map((entry) => {
            if (entry.kind === 'gap') {
              return (
                <div key={entry.gap.id} className="loom-gap px-5 py-4 text-sm text-[var(--cloth-ink-muted)]">
                  <span className="font-medium text-[var(--cloth-ink-soft)]">Unwoven gap</span> — {entry.gap.label} · {fmtClock(entry.gap.startTime)}–{fmtClock(entry.gap.endTime)}
                </div>
              );
            }
            const ev = entry.event;
            const dye = dyeForApp(ev.app);
            const mins = durationMin(ev);
            const padY = Math.min(28, Math.max(12, mins * 2));

            return (
              <button
                key={ev.id}
                type="button"
                onClick={() => onOpenEvent(ev)}
                style={{ paddingTop: padY, paddingBottom: padY }}
                className={`w-full text-left px-5 transition-opacity hover:opacity-90 flex items-start justify-between gap-4 thread-pattern-${dye} ${
                  ev.isHeirloom ? 'loom-heirloom' : ''
                }`}
              >
                <div className="min-w-0 space-y-1">
                  <div className="text-xs text-[var(--cloth-ink-muted)]">
                    <span className="text-[var(--cloth-ink-soft)] font-medium">{ev.app}</span>
                    {' · '}
                    <span>{patternLabelForDye(dye)}</span>
                    {ev.isHeirloom && <span className="text-[var(--weld-ink)] font-medium"> · Heirloom</span>}
                    {ev.sourceOrigin === 'imported' && <span> · imported</span>}
                  </div>
                  <div className="font-display text-lg text-[var(--cloth-ink)] leading-snug">
                    {ev.screenTitle}
                  </div>
                  {(ev.folder || ev.accountOrChat || ev.visibleText) && (
                    <p className="text-sm text-[var(--cloth-ink-soft)] line-clamp-2">
                      {ev.folder || ev.accountOrChat || ev.visibleText}
                    </p>
                  )}
                </div>
                <div className="text-xs text-[var(--cloth-ink-muted)] shrink-0 text-right">
                  <div>{fmtClock(ev.startTime)}</div>
                  <div>{mins} min</div>
                </div>
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}
