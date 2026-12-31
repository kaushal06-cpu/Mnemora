import type { FormEvent } from 'react';
import type { AskResult, MemoryEvent } from '../lib/types';

interface LoomAskViewProps {
  draft: string;
  history: AskResult[];
  onDraftChange: (text: string) => void;
  onSubmitQuestion: (question: string) => void;
  onOpenEvent: (event: MemoryEvent) => void;
  onClearHistory: () => void;
}

const EXAMPLE_PROMPTS = [
  'What images did I open yesterday?',
  'Which folder and photo did I look at in Gallery this morning?',
  'What did I search on Reddit last week?',
  'What am I doing right now, and what was I doing just before?',
  'Where did I first see this image?',
  'Show my loose ends',
];

export function LoomAskView({
  draft,
  history,
  onDraftChange,
  onSubmitQuestion,
  onOpenEvent,
  onClearHistory,
}: LoomAskViewProps) {
  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    const clean = draft.trim();
    if (!clean) return;
    onSubmitQuestion(clean);
  }

  return (
    <div className="space-y-8 max-w-3xl">
      <header className="pb-5 loom-stitch-rule flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-3xl sm:text-4xl text-[var(--cloth-ink)]">Ask</h1>
          <p className="text-sm text-[var(--cloth-ink-muted)] mt-1">
            Answers strictly from recorded items. Typed drafts and history stay saved across tabs and reloads.
          </p>
        </div>
        {history.length > 0 && (
          <button
            type="button"
            onClick={onClearHistory}
            className="text-xs border-b border-[var(--cloth-ink-muted)] pb-0.5 text-[var(--cloth-ink-muted)] hover:text-[var(--cloth-ink)]"
          >
            Clear history
          </button>
        )}
      </header>

      <form onSubmit={handleSubmit} className="space-y-3">
        <label htmlFor="loom-ask-input" className="block text-sm text-[var(--cloth-ink-soft)]">
          Ask about something you opened, searched, or kept
        </label>
        <div className="flex flex-col sm:flex-row gap-3">
          <input
            id="loom-ask-input"
            value={draft}
            onChange={(e) => onDraftChange(e.target.value)}
            placeholder="Type a question — it is saved automatically as you switch tabs…"
            className="flex-1 bg-[var(--cloth-raised)] border border-[var(--stitch)] px-4 py-3 text-[15px] text-[var(--cloth-ink)] placeholder:text-[var(--cloth-ink-muted)] focus:border-[var(--madder)] focus:outline-none"
          />
          <button
            type="submit"
            className="bg-[var(--madder)] text-[#E9ECE6] px-6 py-3 text-sm font-medium hover:opacity-90 transition-opacity shrink-0"
          >
            Ask
          </button>
        </div>
        <div className="flex flex-wrap gap-x-4 gap-y-2 pt-1">
          {EXAMPLE_PROMPTS.map((q) => (
            <button
              key={q}
              type="button"
              onClick={() => onSubmitQuestion(q)}
              className="text-xs text-[var(--cloth-ink-soft)] border-b border-dashed border-[var(--stitch)] hover:border-[var(--madder)] hover:text-[var(--cloth-ink)] pb-0.5"
            >
              {q}
            </button>
          ))}
        </div>
      </form>

      {history.length === 0 ? (
        <div className="py-8 loom-stitch-top text-sm leading-relaxed text-[var(--cloth-ink-muted)]">
          No questions asked yet. Every answer will cite exact recorded sources, never invent missing folders or links, and show unwoven gaps whenever capture was paused. Text captured from screens is always treated strictly as passive data.
        </div>
      ) : (
        <div className="divide-y divide-[var(--stitch)]">
          {history.map((res) => (
            <article key={res.id} className="py-6 space-y-4">
              <div className="space-y-1">
                <div className="text-xs text-[var(--cloth-ink-muted)]">
                  {new Date(res.createdAt).toLocaleString()} · {res.totalMatches} match{res.totalMatches === 1 ? '' : 'es'}
                  {res.query.returnAll ? ' · complete list' : ''}
                </div>
                <h2 className="font-display text-xl text-[var(--cloth-ink)]">{res.query.raw}</h2>
                <p className="text-[15px] leading-relaxed text-[var(--cloth-ink-soft)]">{res.answer}</p>
              </div>

              {res.gaps.length > 0 && (
                <div className="loom-gap px-4 py-3 text-xs text-[var(--cloth-ink-soft)]">
                  Unwoven gap during this window:{' '}
                  {res.gaps.map((g) => g.label).join('; ')}
                </div>
              )}

              {res.events.length > 0 && (
                <div className="space-y-2.5 pt-1">
                  {res.events.map((ev) => (
                    <button
                      key={ev.id}
                      type="button"
                      onClick={() => onOpenEvent(ev)}
                      className="w-full loom-swatch p-4 text-left flex items-start justify-between gap-4 hover:border-[var(--madder)] transition-colors"
                    >
                      <div className="min-w-0 space-y-1">
                        <div className="text-xs text-[var(--cloth-ink-muted)]">
                          {ev.app}
                          {ev.folder ? ` · ${ev.folder}` : ''}
                          {ev.accountOrChat ? ` · ${ev.accountOrChat}` : ''}
                        </div>
                        <div className="font-display text-base text-[var(--cloth-ink)]">
                          {ev.screenTitle}
                        </div>
                      </div>
                      <span className="text-xs text-[var(--madder)] shrink-0">Open source</span>
                    </button>
                  ))}
                </div>
              )}
            </article>
          ))}
        </div>
      )}
    </div>
  );
}
