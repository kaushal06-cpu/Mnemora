import { ArrowUpRight, Clock, Pause, Play, Sparkles } from 'lucide-react';
import { MemoryThumb } from './MemoryThumb';
import type { MemoryEvent, UniqueImage } from '../lib/types';

interface NowViewProps {
  events: MemoryEvent[];
  images: UniqueImage[];
  capturing: boolean;
  unsureCount: number;
  sampleDataActive: boolean;
  onToggleCapture: () => void;
  onOpenEvent: (event: MemoryEvent) => void;
  onQuickAsk: (question: string) => void;
  onGoToReview: () => void;
}

function fmtTime(iso: string): string {
  return new Date(iso).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' });
}

const STARTER_QUESTIONS = [
  'What images did I open yesterday?',
  'Which folder and photo did I look at in Gallery this morning?',
  'What did I search for on Google or Reddit last week?',
  'What did I leave unfinished?',
  'What files, screenshots and photos did I make recently?',
  'Where did I first see this image, and where else have I seen it?',
];

export function NowView({
  events,
  images,
  capturing,
  unsureCount,
  sampleDataActive,
  onToggleCapture,
  onOpenEvent,
  onQuickAsk,
  onGoToReview,
}: NowViewProps) {
  const sorted = [...events].sort((a, b) => b.startTime.localeCompare(a.startTime));
  const current = events.find((e) => e.isCurrent) ?? sorted[0];
  const previous = events.find((e) => e.isPrevious && e.id !== current?.id) ?? sorted[1];
  const unfinished = sorted.filter((e) => e.unfinished);
  const recentVisuals = sorted.filter((e) => e.thumbnail).slice(0, 6);

  return (
    <div className="space-y-8">
      {/* Top quiet header row */}
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 className="text-2xl sm:text-3xl font-semibold tracking-tight text-[var(--text)]">
            Now
          </h2>
          <p className="text-sm text-[var(--text-muted)] mt-1">
            {capturing ? 'Capturing is active locally' : 'Capture is paused — new activity is not being logged'}
            {sampleDataActive ? ' · Exploring sample vault' : ''}
            {' · '}
            <span className="font-mono tabular-nums">{events.length}</span> events
            {' · '}
            <span className="font-mono tabular-nums">{images.length}</span> unique images
          </p>
        </div>

        <button
          type="button"
          onClick={onToggleCapture}
          className={`lg:hidden inline-flex items-center gap-2 rounded-xl px-4 py-2 text-sm font-medium border transition-colors whitespace-nowrap shrink-0 ${
            capturing
              ? 'border-[var(--border-strong)] bg-[var(--surface)] text-[var(--text)] hover:border-[var(--violet)]'
              : 'border-[var(--teal)] bg-[var(--teal-soft)] text-[var(--teal)]'
          }`}
        >
          {capturing ? <Pause className="h-4 w-4" /> : <Play className="h-4 w-4" />}
          {capturing ? 'Pause capture' : 'Resume capture'}
        </button>
      </div>

      {/* Main split: Current activity spotlight + Just before */}
      {current ? (
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-5 items-stretch">
          <button
            type="button"
            onClick={() => onOpenEvent(current)}
            className="lg:col-span-8 mn-gradient-border overflow-hidden text-left group flex flex-col sm:flex-row transition-transform motion-safe:hover:-translate-y-0.5"
          >
            <div className="sm:w-64 md:w-72 aspect-[16/10] sm:aspect-auto shrink-0 overflow-hidden bg-[var(--bg-subtle)]">
              <MemoryThumb event={current} className="w-full h-full motion-safe:group-hover:scale-[1.02] transition-transform duration-300" />
            </div>
            <div className="p-6 flex flex-col justify-between gap-4 min-w-0 flex-1">
              <div>
                <div className="flex items-center gap-2 text-xs text-[var(--teal)] font-medium">
                  <span>Current activity</span>
                  <span aria-hidden="true" className="text-[var(--text-muted)]">·</span>
                  <span className="text-[var(--text-muted)] font-normal">{current.app}</span>
                  <span aria-hidden="true" className="text-[var(--text-muted)]">·</span>
                  <span className="text-[var(--text-muted)] font-mono tabular-nums font-normal">
                    {fmtTime(current.startTime)}
                  </span>
                </div>
                <h3 className="text-xl font-semibold text-[var(--text)] mt-2 leading-snug">
                  {current.screenTitle}
                </h3>
                <p className="text-sm text-[var(--text-secondary)] mt-2 leading-relaxed line-clamp-3">
                  {current.caption}
                </p>
              </div>
              <div className="flex items-center justify-between gap-3 pt-2 border-t border-[var(--border)] text-xs text-[var(--text-muted)]">
                <span className="truncate">{current.categoryPath.join(' › ')}</span>
                <span className="inline-flex items-center gap-1 text-[var(--violet)] font-medium shrink-0">
                  Inspect source
                  <ArrowUpRight className="h-3.5 w-3.5" />
                </span>
              </div>
            </div>
          </button>

          <div className="lg:col-span-4 flex flex-col gap-4">
            {previous && (
              <button
                type="button"
                onClick={() => onOpenEvent(previous)}
                className="mn-card p-5 text-left hover:border-[var(--border-strong)] transition-colors flex-1 flex flex-col justify-between"
              >
                <div>
                  <div className="flex items-center gap-2 text-xs text-[var(--text-muted)]">
                    <Clock className="h-3.5 w-3.5" />
                    <span>Just before</span>
                    <span aria-hidden="true">·</span>
                    <span>{previous.app}</span>
                  </div>
                  <h3 className="text-base font-semibold text-[var(--text)] mt-2 leading-snug">
                    {previous.screenTitle}
                  </h3>
                  <p className="text-xs text-[var(--text-secondary)] mt-1.5 line-clamp-2 leading-relaxed">
                    {previous.folder ? `${previous.folder} · ` : ''}
                    {previous.unfinished ? previous.unfinished.progressLabel : previous.caption}
                  </p>
                </div>
                <div className="text-xs text-[var(--text-muted)] font-mono tabular-nums pt-3 mt-3 border-t border-[var(--border)] flex justify-between">
                  <span>{fmtTime(previous.startTime)}</span>
                  <span className="text-[var(--violet)] font-sans font-medium">Open detail</span>
                </div>
              </button>
            )}

            {unsureCount > 0 && (
              <button
                type="button"
                onClick={onGoToReview}
                className="mn-card p-4 text-left hover:border-[var(--gold)] transition-colors flex items-center justify-between gap-3"
              >
                <div className="min-w-0">
                  <div className="text-sm font-medium text-[var(--text)]">
                    <span className="font-mono tabular-nums text-[var(--gold)]">{unsureCount}</span> items waiting in Review
                  </div>
                  <p className="text-xs text-[var(--text-muted)] mt-0.5 truncate">
                    Low-confidence matches &amp; unnamed clusters
                  </p>
                </div>
                <ArrowUpRight className="h-4 w-4 text-[var(--gold)] shrink-0" />
              </button>
            )}
          </div>
        </div>
      ) : (
        <div className="mn-card p-10 text-center">
          <h3 className="text-lg font-semibold text-[var(--text)]">Your memory vault is empty</h3>
          <p className="text-sm text-[var(--text-muted)] mt-2 max-w-md mx-auto">
            Save a link, note, or image using the Save memory button above to start building your private local timeline.
          </p>
        </div>
      )}

      {/* Ask starters */}
      <section className="space-y-3">
        <div className="flex items-center justify-between gap-2">
          <h3 className="text-base font-semibold text-[var(--text)]">Ask your memory</h3>
          <span className="text-xs text-[var(--text-muted)]">Always returns original sources</span>
        </div>
        <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-3">
          {STARTER_QUESTIONS.map((q) => (
            <button
              key={q}
              type="button"
              onClick={() => onQuickAsk(q)}
              className="mn-card px-4 py-3.5 text-left text-sm text-[var(--text-secondary)] hover:text-[var(--text)] hover:border-[var(--violet)] transition-colors flex items-start gap-2.5"
            >
              <Sparkles className="h-4 w-4 text-[var(--violet)] shrink-0 mt-0.5" />
              <span className="leading-snug">{q}</span>
            </button>
          ))}
        </div>
      </section>

      {/* Unfinished items */}
      {unfinished.length > 0 && (
        <section className="space-y-3">
          <h3 className="text-base font-semibold text-[var(--text)]">Left unfinished</h3>
          <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
            {unfinished.map((item) => (
              <button
                key={item.id}
                type="button"
                onClick={() => onOpenEvent(item)}
                className="mn-card p-4 text-left hover:border-[var(--border-strong)] transition-colors flex items-start gap-3.5"
              >
                <div className="h-14 w-14 rounded-xl overflow-hidden border border-[var(--border)] shrink-0 bg-[var(--bg-subtle)]">
                  <MemoryThumb event={item} compact className="h-full w-full" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-sm font-medium text-[var(--text)] truncate">{item.screenTitle}</div>
                  <div className="text-xs text-[var(--text-muted)] mt-1">
                    {item.app} · {item.unfinished?.progressLabel}
                  </div>
                  <div className="text-xs text-[var(--text-secondary)] mt-1.5 line-clamp-1">
                    {item.visibleText || item.caption}
                  </div>
                </div>
              </button>
            ))}
          </div>
        </section>
      )}

      {/* Recent visual sightings */}
      {recentVisuals.length > 0 && (
        <section className="space-y-3">
          <h3 className="text-base font-semibold text-[var(--text)]">Recent sightings</h3>
          <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-6 gap-3.5">
            {recentVisuals.map((ev) => (
              <button
                key={ev.id}
                type="button"
                onClick={() => onOpenEvent(ev)}
                className="group text-left space-y-2 focus-visible:outline-none"
              >
                <div className="aspect-[4/3] rounded-2xl overflow-hidden border border-[var(--border)] bg-[var(--bg-subtle)]">
                  <MemoryThumb
                    event={ev}
                    className="h-full w-full motion-safe:group-hover:scale-105 transition-transform duration-300"
                  />
                </div>
                <div className="px-0.5">
                  <div className="text-xs font-medium text-[var(--text)] truncate">{ev.screenTitle}</div>
                  <div className="text-[11px] text-[var(--text-muted)] truncate">
                    {ev.app} · <span className="font-mono tabular-nums">{fmtTime(ev.startTime)}</span>
                  </div>
                </div>
              </button>
            ))}
          </div>
        </section>
      )}
    </div>
  );
}
