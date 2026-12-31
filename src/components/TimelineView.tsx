import { useMemo, useState } from 'react';
import { PauseCircle } from 'lucide-react';
import { MemoryThumb } from './MemoryThumb';
import type { AppName, CaptureGap, ContentType, MemoryEvent } from '../lib/types';

interface TimelineViewProps {
  events: MemoryEvent[];
  gaps: CaptureGap[];
  onOpenEvent: (event: MemoryEvent) => void;
}

function getDayHeading(iso: string): string {
  const d = new Date(iso);
  const now = new Date();
  const startToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const startItem = new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
  const diffDays = Math.round((startToday - startItem) / 86400_000);

  if (diffDays === 0) return 'Today';
  if (diffDays === 1) return 'Yesterday';
  return d.toLocaleDateString(undefined, { weekday: 'long', month: 'short', day: 'numeric' });
}

function fmtClock(iso: string): string {
  return new Date(iso).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' });
}

export function TimelineView({ events, gaps, onOpenEvent }: TimelineViewProps) {
  const [appFilter, setAppFilter] = useState<'all' | AppName>('all');
  const [typeFilter, setTypeFilter] = useState<'all' | ContentType>('all');

  const apps = useMemo(
    () => Array.from(new Set(events.map((e) => e.app))).sort(),
    [events]
  );

  const grouped = useMemo(() => {
    const entries: {
      dayKey: string;
      dayLabel: string;
      items: ({ kind: 'event'; sortMs: number; event: MemoryEvent } | { kind: 'gap'; sortMs: number; gap: CaptureGap })[];
    }[] = [];

    const map = new Map<string, { dayLabel: string; items: ({ kind: 'event'; sortMs: number; event: MemoryEvent } | { kind: 'gap'; sortMs: number; gap: CaptureGap })[] }>();

    const ensure = (iso: string) => {
      const d = new Date(iso);
      const key = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
      if (!map.has(key)) {
        map.set(key, { dayLabel: getDayHeading(iso), items: [] });
      }
      return map.get(key)!;
    };

    for (const ev of events) {
      if (appFilter !== 'all' && ev.app !== appFilter) continue;
      if (typeFilter !== 'all' && ev.contentType !== typeFilter) continue;
      ensure(ev.startTime).items.push({ kind: 'event', sortMs: new Date(ev.startTime).getTime(), event: ev });
    }

    if (appFilter === 'all' && typeFilter === 'all') {
      for (const gap of gaps) {
        ensure(gap.startTime).items.push({ kind: 'gap', sortMs: new Date(gap.startTime).getTime(), gap });
      }
    }

    for (const [dayKey, group] of Array.from(map.entries()).sort((a, b) => b[0].localeCompare(a[0]))) {
      group.items.sort((a, b) => b.sortMs - a.sortMs);
      entries.push({ dayKey, dayLabel: group.dayLabel, items: group.items });
    }
    return entries;
  }, [events, gaps, appFilter, typeFilter]);

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 className="text-2xl sm:text-3xl font-semibold tracking-tight text-[var(--text)]">
            Timeline
          </h2>
          <p className="text-sm text-[var(--text-muted)] mt-1">
            Chronological log in your local time zone, including paused capture gaps.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <select
            aria-label="Filter timeline by app"
            value={appFilter}
            onChange={(e) => setAppFilter(e.target.value as 'all' | AppName)}
            className="rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3 py-2 text-xs font-medium text-[var(--text)] focus:border-[var(--violet)] focus:outline-none"
          >
            <option value="all">All apps</option>
            {apps.map((a) => (
              <option key={a} value={a}>{a}</option>
            ))}
          </select>

          <select
            aria-label="Filter timeline by content type"
            value={typeFilter}
            onChange={(e) => setTypeFilter(e.target.value as 'all' | ContentType)}
            className="rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3 py-2 text-xs font-medium text-[var(--text)] focus:border-[var(--violet)] focus:outline-none"
          >
            <option value="all">All types</option>
            <option value="photo">Photos</option>
            <option value="screenshot">Screenshots</option>
            <option value="document">Documents</option>
            <option value="search">Searches</option>
            <option value="receipt">Receipts</option>
            <option value="chat">Chats</option>
            <option value="art">Art</option>
          </select>
        </div>
      </div>

      {grouped.length === 0 ? (
        <div className="mn-card p-10 text-center">
          <h3 className="text-base font-semibold text-[var(--text)]">No events match this filter</h3>
          <p className="text-sm text-[var(--text-muted)] mt-1.5">
            Try clearing your app or content type filter.
          </p>
        </div>
      ) : (
        <div className="space-y-8">
          {grouped.map((group) => (
            <section key={group.dayKey} className="space-y-3">
              <div className="flex items-baseline gap-3 pb-2 border-b border-[var(--border)]">
                <h3 className="text-base font-semibold text-[var(--text)]">{group.dayLabel}</h3>
                <span className="text-xs text-[var(--text-muted)] font-mono tabular-nums">
                  {group.items.filter((i) => i.kind === 'event').length} recorded
                </span>
              </div>

              <div className="space-y-2.5">
                {group.items.map((entry) => {
                  if (entry.kind === 'gap') {
                    return (
                      <div
                        key={entry.gap.id}
                        className="flex items-center gap-3 rounded-2xl border border-dashed border-[var(--border-strong)] bg-[var(--bg-subtle)] px-4 py-3 text-xs text-[var(--text-muted)]"
                      >
                        <PauseCircle className="h-4 w-4 text-[var(--gold)] shrink-0" />
                        <span className="font-medium text-[var(--text-secondary)]">Capture gap</span>
                        <span aria-hidden="true">·</span>
                        <span>{entry.gap.label}</span>
                        <span aria-hidden="true">·</span>
                        <span className="font-mono tabular-nums">
                          {fmtClock(entry.gap.startTime)}–{fmtClock(entry.gap.endTime)}
                        </span>
                      </div>
                    );
                  }

                  const ev = entry.event;
                  return (
                    <button
                      key={ev.id}
                      type="button"
                      onClick={() => onOpenEvent(ev)}
                      className="mn-card w-full p-3.5 sm:p-4 text-left hover:border-[var(--border-strong)] transition-colors flex items-center gap-4"
                    >
                      <span className="w-12 shrink-0 text-xs font-mono tabular-nums text-[var(--text-muted)] hidden sm:block">
                        {fmtClock(ev.startTime)}
                      </span>
                      <div className="h-14 w-20 rounded-xl overflow-hidden border border-[var(--border)] bg-[var(--bg-subtle)] shrink-0">
                        <MemoryThumb event={ev} compact className="h-full w-full" />
                      </div>
                      <div className="min-w-0 flex-1">
                        <div className="flex flex-wrap items-center gap-x-2 gap-y-0.5 text-xs text-[var(--text-muted)]">
                          <span className="text-[var(--text-secondary)] font-medium">{ev.app}</span>
                          {ev.folder && (
                            <>
                              <span aria-hidden="true">·</span>
                              <span className="truncate">{ev.folder}</span>
                            </>
                          )}
                          {ev.accountOrChat && (
                            <>
                              <span aria-hidden="true">·</span>
                              <span className="truncate">{ev.accountOrChat}</span>
                            </>
                          )}
                          <span aria-hidden="true">·</span>
                          <span className="capitalize">{ev.contentType.replace('_', ' ')}</span>
                          <span aria-hidden="true">·</span>
                          <span className="font-mono tabular-nums sm:hidden">{fmtClock(ev.startTime)}</span>
                        </div>
                        <div className="text-sm font-medium text-[var(--text)] mt-0.5 truncate">
                          {ev.screenTitle}
                        </div>
                        <div className="text-xs text-[var(--text-muted)] mt-0.5 truncate">
                          {ev.caption}
                        </div>
                      </div>
                      <div className="hidden md:flex flex-col items-end shrink-0 gap-1 text-xs">
                        <span className="font-mono tabular-nums text-[var(--text-muted)]">
                          {Math.round(ev.confidence * 100)}%
                        </span>
                        {ev.needsReview && (
                          <span className="text-[11px] font-medium text-[var(--gold)]">Unsure</span>
                        )}
                      </div>
                    </button>
                  );
                })}
              </div>
            </section>
          ))}
        </div>
      )}
    </div>
  );
}
