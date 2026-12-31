import type { MemoryEvent } from '../lib/types';

interface LoomLooseEndsViewProps {
  events: MemoryEvent[];
  onOpenEvent: (event: MemoryEvent) => void;
  onResolveLooseEnd: (eventId: string) => void;
}

const STATE_LABELS: Record<'open_page' | 'draft' | 'half_read', string> = {
  open_page: 'Open page',
  draft: 'Unfinished draft',
  half_read: 'Half-read item',
};

export function LoomLooseEndsView({ events, onOpenEvent, onResolveLooseEnd }: LoomLooseEndsViewProps) {
  const looseEnds = events
    .filter((ev) => Boolean(ev.unfinished))
    .sort((a, b) => new Date(b.startTime).getTime() - new Date(a.startTime).getTime());

  return (
    <div className="space-y-8 max-w-3xl">
      <header className="pb-5 loom-stitch-rule">
        <h1 className="text-3xl sm:text-4xl text-[var(--cloth-ink)]">Loose ends</h1>
        <p className="text-sm text-[var(--cloth-ink-muted)] mt-1">
          Open pages, half-read items, and drafts waiting for you to pick them back up.
        </p>
      </header>

      {looseEnds.length === 0 ? (
        <section className="loom-gap p-8 space-y-2">
          <h2 className="font-display text-2xl text-[var(--cloth-ink)]">No loose ends tied here</h2>
          <p className="text-sm leading-relaxed text-[var(--cloth-ink-soft)]">
            When you record a draft, open page, or half-read item — or mark any saved record as unfinished — it stays gathered here with a direct link back until you close it.
          </p>
        </section>
      ) : (
        <div className="divide-y divide-[var(--stitch)]">
          {looseEnds.map((ev) => {
            const state = ev.unfinished!;
            return (
              <article key={ev.id} className="py-5 flex flex-col sm:flex-row sm:items-start justify-between gap-4">
                <div className="space-y-1.5 min-w-0">
                  <div className="text-xs text-[var(--madder)] font-medium">
                    {STATE_LABELS[state.state]}
                    {state.progressLabel ? ` · ${state.progressLabel}` : ''}
                  </div>
                  <h2 className="font-display text-xl text-[var(--cloth-ink)] leading-snug">
                    {ev.screenTitle}
                  </h2>
                  <div className="text-xs text-[var(--cloth-ink-muted)]">
                    {ev.app}
                    {ev.folder ? ` · ${ev.folder}` : ''}
                    {' · '}
                    {new Date(ev.startTime).toLocaleString()}
                  </div>
                  {ev.visibleText && (
                    <p className="text-sm text-[var(--cloth-ink-soft)] line-clamp-2 pt-1">
                      {ev.visibleText}
                    </p>
                  )}
                  {ev.urlOrDeepLink && (
                    <div className="text-xs text-[var(--woad)] truncate pt-0.5">
                      {ev.urlOrDeepLink}
                    </div>
                  )}
                </div>

                <div className="flex sm:flex-col items-start sm:items-end gap-2 shrink-0 text-sm">
                  <button
                    type="button"
                    onClick={() => onOpenEvent(ev)}
                    className="border border-[var(--cloth-ink-muted)] px-3.5 py-1.5 text-[var(--cloth-ink)] hover:border-[var(--madder)]"
                  >
                    Return to item
                  </button>
                  <button
                    type="button"
                    onClick={() => onResolveLooseEnd(ev.id)}
                    className="text-xs border-b border-dashed border-[var(--verdigris)] text-[var(--verdigris)] pb-0.5 hover:opacity-80"
                  >
                    Mark finished
                  </button>
                </div>
              </article>
            );
          })}
        </div>
      )}
    </div>
  );
}
