import { useEffect, useRef, useState, type FormEvent } from 'react';
import {
  AlertTriangle,
  ArrowRight,
  ExternalLink,
  Lock,
  PauseCircle,
  Search,
  Send,
  ShieldCheck,
} from 'lucide-react';
import { MemoryThumb } from './MemoryThumb';
import { runLocalQuery } from '../lib/queryEngine';
import type { AskResult, CaptureGap, FaceGroup, MemoryEvent, UniqueImage } from '../lib/types';

interface AskViewProps {
  events: MemoryEvent[];
  images: UniqueImage[];
  gaps: CaptureGap[];
  faceGroups: FaceGroup[];
  cloudSynthesisEnabled: boolean;
  initialQuestion?: string;
  onToggleCloudSynthesis: () => void;
  onOpenEvent: (event: MemoryEvent) => void;
  onClearInitialQuestion: () => void;
}

const EXAMPLE_QUESTIONS = [
  'What images did I open yesterday?',
  'Which folder and photo did I look at in Gallery this morning?',
  'What did I search for on Google or Reddit last week?',
  'What did I leave unfinished?',
  'What files, screenshots and photos did I make recently?',
  'What am I doing right now, and what was I doing just before?',
  'Where did I first see this image, and where else have I seen it?',
];

const PAGE_SIZE = 6;

function fmtDateTime(iso: string): string {
  return new Date(iso).toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export function AskView({
  events,
  images,
  gaps,
  faceGroups,
  cloudSynthesisEnabled,
  initialQuestion,
  onToggleCloudSynthesis,
  onOpenEvent,
  onClearInitialQuestion,
}: AskViewProps) {
  const [input, setInput] = useState('');
  const [loading, setLoading] = useState(false);
  const [history, setHistory] = useState<AskResult[]>([]);
  const [pagesByIdx, setPagesByIdx] = useState<Record<number, number>>({});
  const consumedInitialRef = useRef<string | undefined>(undefined);

  useEffect(() => {
    if (!initialQuestion) {
      consumedInitialRef.current = undefined;
      return;
    }
    if (consumedInitialRef.current === initialQuestion) return;
    consumedInitialRef.current = initialQuestion;
    const localResult = runLocalQuery(initialQuestion, events, images, gaps, faceGroups);
    setHistory((prev) => [localResult, ...prev]);
    onClearInitialQuestion();
  }, [initialQuestion, events, images, gaps, faceGroups, onClearInitialQuestion]);

  async function submitQuestion(questionText: string) {
    const q = questionText.trim();
    if (!q) return;
    setInput('');

    // Always retrieve deterministically locally first (returns ALL matches, checks gaps)
    const localResult = runLocalQuery(q, events, images, gaps, faceGroups);

    if (!cloudSynthesisEnabled || localResult.hasNoRecords) {
      setHistory((prev) => [localResult, ...prev]);
      return;
    }

    setLoading(true);
    try {
      const resp = await fetch('/api/ask', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          question: q,
          records: localResult.events.slice(0, 40).map((e) => ({
            id: e.id,
            app: e.app,
            screenTitle: e.screenTitle,
            startTime: e.startTime,
            folder: e.folder,
            accountOrChat: e.accountOrChat,
            urlOrDeepLink: e.urlOrDeepLink,
            contentType: e.contentType,
            caption: e.caption,
            visibleText: e.visibleText,
            searchQuery: e.searchQuery,
          })),
          gaps: localResult.gaps.map((g) => ({
            label: g.label,
            startTime: g.startTime,
            endTime: g.endTime,
          })),
        }),
      });
      const data = (await resp.json()) as { answer?: string; error?: string };
      if (!resp.ok || !data.answer) {
        setHistory((prev) => [
          {
            ...localResult,
            error: data.error ?? 'Could not reach synthesis service. Showing direct local results instead.',
          },
          ...prev,
        ]);
      } else {
        setHistory((prev) => [
          {
            ...localResult,
            answer: data.answer!,
            mode: 'cloud_synthesis',
          },
          ...prev,
        ]);
      }
    } catch {
      setHistory((prev) => [
        {
          ...localResult,
          error: 'Optional synthesis request failed. Showing direct local results instead.',
        },
        ...prev,
      ]);
    } finally {
      setLoading(false);
    }
  }

  function handleFormSubmit(e: FormEvent) {
    e.preventDefault();
    void submitQuestion(input);
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 className="text-2xl sm:text-3xl font-semibold tracking-tight text-[var(--text)]">
            Ask
          </h2>
          <p className="text-sm text-[var(--text-muted)] mt-1">
            Answers come only from retrieved records with original source cards. Captured screen text is treated strictly as data.
          </p>
        </div>

        <button
          type="button"
          onClick={onToggleCloudSynthesis}
          className={`inline-flex items-center gap-2 rounded-xl border px-3.5 py-2 text-xs font-medium transition-colors whitespace-nowrap shrink-0 ${
            cloudSynthesisEnabled
              ? 'border-[var(--violet)] bg-[var(--violet-soft)] text-[var(--violet)]'
              : 'border-[var(--border)] bg-[var(--surface)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
          }`}
        >
          {cloudSynthesisEnabled ? <ShieldCheck className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
          {cloudSynthesisEnabled ? 'Optional synthesis: ON' : 'Local only (0 network)'}
        </button>
      </div>

      {/* Input form */}
      <form onSubmit={handleFormSubmit} className="mn-gradient-border p-2 flex items-center gap-2">
        <Search className="h-4 w-4 text-[var(--text-muted)] ml-2.5 shrink-0" />
        <label htmlFor="ask-input" className="sr-only">
          Ask a question about your memories
        </label>
        <input
          id="ask-input"
          value={input}
          onChange={(e) => setInput(e.target.value)}
          placeholder="Ask about yesterday’s images, unfinished tabs, searches, or where you first saw something…"
          className="flex-1 bg-transparent py-2.5 text-sm text-[var(--text)] placeholder:text-[var(--text-muted)] focus:outline-none min-w-0"
        />
        <button
          type="submit"
          disabled={loading}
          className="inline-flex items-center gap-2 rounded-xl bg-[var(--violet)] px-4 py-2 text-sm font-medium text-white hover:opacity-95 transition-opacity disabled:opacity-60 whitespace-nowrap shrink-0"
        >
          <Send className="h-3.5 w-3.5" />
          {loading ? 'Checking…' : 'Ask'}
        </button>
      </form>

      {/* Prompt suggestions */}
      <div className="flex flex-wrap gap-2">
        {EXAMPLE_QUESTIONS.map((q) => (
          <button
            key={q}
            type="button"
            onClick={() => void submitQuestion(q)}
            className="rounded-xl border border-[var(--border)] bg-[var(--surface)] px-3 py-1.5 text-xs text-[var(--text-secondary)] hover:text-[var(--text)] hover:border-[var(--violet)] transition-colors text-left"
          >
            {q}
          </button>
        ))}
      </div>

      {/* Empty intro state */}
      {history.length === 0 && (
        <div className="mn-card p-8 text-center">
          <h3 className="text-base font-semibold text-[var(--text)]">Ask any question above</h3>
          <p className="text-sm text-[var(--text-muted)] mt-1.5 max-w-lg mx-auto leading-relaxed">
            Every question is parsed into a structured filter (time range in your local zone, content type, app, person, and free text). “All” questions return every matching record with paging.
          </p>
        </div>
      )}

      {/* Results list */}
      <div className="space-y-6">
        {history.map((res, idx) => {
          const currentPage = pagesByIdx[idx] ?? 1;
          const totalPages = Math.max(1, Math.ceil(res.events.length / PAGE_SIZE));
          const pageItems = res.events.slice((currentPage - 1) * PAGE_SIZE, currentPage * PAGE_SIZE);

          return (
            <article key={`${res.query.raw}-${idx}`} className="mn-card p-5 sm:p-6 space-y-5">
              <div className="space-y-2">
                <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-[var(--text-muted)]">
                  <span>
                    Mode:{' '}
                    <span className="text-[var(--text-secondary)] font-medium">
                      {res.mode === 'cloud_synthesis' ? 'Optional grounded synthesis' : 'Local deterministic'}
                    </span>
                    {res.query.returnAll && ' · Complete match list (no top-k cutoff)'}
                  </span>
                  <span className="font-mono tabular-nums">
                    {res.totalMatches} match{res.totalMatches === 1 ? '' : 'es'}
                  </span>
                </div>
                <h3 className="text-lg font-semibold text-[var(--text)]">{res.query.raw}</h3>
                <p className="text-sm leading-relaxed text-[var(--text-secondary)]">{res.answer}</p>

                {/* Structured query transparency */}
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1 pt-1 text-xs text-[var(--text-muted)] font-mono">
                  <span>Parsed:</span>
                  {res.query.timeLabel && <span>time={res.query.timeLabel}</span>}
                  {res.query.apps.length > 0 && <span>apps={res.query.apps.join(',')}</span>}
                  {res.query.contentTypes.length > 0 && (
                    <span>types={res.query.contentTypes.join(',')}</span>
                  )}
                  <span>intent={res.query.intent}</span>
                </div>
              </div>

              {res.error && (
                <div className="rounded-xl border border-[var(--gold)]/40 bg-[var(--gold-soft)] px-4 py-2.5 text-xs text-[var(--gold)] flex items-center gap-2">
                  <AlertTriangle className="h-4 w-4 shrink-0" />
                  <span>{res.error}</span>
                </div>
              )}

              {res.gaps.length > 0 && (
                <div className="rounded-xl border border-dashed border-[var(--gold)]/50 bg-[var(--bg-subtle)] px-4 py-3 text-xs text-[var(--text-secondary)] flex items-start gap-2.5">
                  <PauseCircle className="h-4 w-4 text-[var(--gold)] shrink-0 mt-0.5" />
                  <div>
                    <span className="font-medium text-[var(--text)]">Capture gap in this window: </span>
                    {res.gaps
                      .map(
                        (g) =>
                          `${g.label} (${fmtDateTime(g.startTime)}–${new Date(g.endTime).toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit' })})`
                      )
                      .join('; ')}
                    .
                  </div>
                </div>
              )}

              {/* Sighting trail for first-seen queries */}
              {res.sightingTrail && res.sightingTrail.length > 0 && (
                <div className="space-y-2 border-t border-[var(--border)] pt-4">
                  <div className="text-xs font-medium text-[var(--text-muted)]">Sighting history</div>
                  <div className="flex flex-wrap items-center gap-2">
                    {res.sightingTrail.map((step, sIdx) => (
                      <div key={step.event.id} className="flex items-center gap-2">
                        <button
                          type="button"
                          onClick={() => onOpenEvent(step.event)}
                          className={`rounded-xl border px-3 py-2 text-left text-xs transition-colors ${
                            step.isFirstSeen
                              ? 'border-[var(--teal)] bg-[var(--teal-soft)] text-[var(--text)]'
                              : 'border-[var(--border)] bg-[var(--bg-subtle)] text-[var(--text-secondary)] hover:border-[var(--border-strong)]'
                          }`}
                        >
                          <div className="font-medium">
                            {step.isFirstSeen ? 'First seen · ' : `${step.order}. `}
                            {step.event.app}
                          </div>
                          <div className="text-[11px] text-[var(--text-muted)] font-mono tabular-nums">
                            {fmtDateTime(step.event.startTime)}
                          </div>
                        </button>
                        {sIdx < res.sightingTrail!.length - 1 && (
                          <ArrowRight className="h-3.5 w-3.5 text-[var(--text-muted)] shrink-0" />
                        )}
                      </div>
                    ))}
                  </div>
                </div>
              )}

              {/* Source cards */}
              {pageItems.length > 0 && (
                <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-3.5 pt-2">
                  {pageItems.map((ev) => (
                    <div
                      key={ev.id}
                      className="rounded-2xl border border-[var(--border)] bg-[var(--bg-subtle)] overflow-hidden flex flex-col"
                    >
                      <div className="aspect-[16/10] overflow-hidden bg-[var(--surface)]">
                        <MemoryThumb event={ev} className="h-full w-full" />
                      </div>
                      <div className="p-3.5 flex flex-col justify-between gap-3 flex-1">
                        <div>
                          <div className="text-[11px] text-[var(--text-muted)] truncate">
                            <span className="text-[var(--text-secondary)] font-medium">{ev.app}</span>
                            {ev.folder ? ` · ${ev.folder}` : ev.accountOrChat ? ` · ${ev.accountOrChat}` : ''}
                          </div>
                          <div className="text-sm font-medium text-[var(--text)] mt-0.5 line-clamp-1">
                            {ev.screenTitle}
                          </div>
                          <div className="text-[11px] font-mono tabular-nums text-[var(--text-muted)] mt-1">
                            {fmtDateTime(ev.startTime)}
                          </div>
                        </div>
                        <button
                          type="button"
                          onClick={() => onOpenEvent(ev)}
                          className="inline-flex items-center justify-between gap-2 rounded-lg border border-[var(--border)] bg-[var(--surface)] px-3 py-1.5 text-xs font-medium text-[var(--text)] hover:border-[var(--violet)] transition-colors"
                        >
                          <span>Open original</span>
                          <ExternalLink className="h-3 w-3 text-[var(--violet)]" />
                        </button>
                      </div>
                    </div>
                  ))}
                </div>
              )}

              {/* Pagination */}
              {totalPages > 1 && (
                <div className="flex items-center justify-between pt-2 border-t border-[var(--border)] text-xs text-[var(--text-muted)]">
                  <span className="font-mono tabular-nums">
                    Page {currentPage} of {totalPages}
                  </span>
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      disabled={currentPage <= 1}
                      onClick={() => setPagesByIdx((p) => ({ ...p, [idx]: currentPage - 1 }))}
                      className="rounded-lg border border-[var(--border)] px-3 py-1 disabled:opacity-40 hover:border-[var(--border-strong)]"
                    >
                      Previous
                    </button>
                    <button
                      type="button"
                      disabled={currentPage >= totalPages}
                      onClick={() => setPagesByIdx((p) => ({ ...p, [idx]: currentPage + 1 }))}
                      className="rounded-lg border border-[var(--border)] px-3 py-1 disabled:opacity-40 hover:border-[var(--border-strong)]"
                    >
                      Next
                    </button>
                  </div>
                </div>
              )}
            </article>
          );
        })}
      </div>
    </div>
  );
}
