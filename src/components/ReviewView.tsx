import { useState } from 'react';
import { Check, FolderPlus, ShieldCheck, UserCheck } from 'lucide-react';
import { MemoryThumb } from './MemoryThumb';
import type { ContentType, CorrectionRule, FaceGroup, MemoryEvent, ProposedCategory } from '../lib/types';

interface ReviewViewProps {
  events: MemoryEvent[];
  faceGroups: FaceGroup[];
  proposedCategories: ProposedCategory[];
  correctionRules: CorrectionRule[];
  onConfirmEventType: (event: MemoryEvent, targetType: ContentType) => void;
  onNameFaceGroup: (groupId: string, label: string) => void;
  onDecideCategory: (categoryId: string, status: 'accepted' | 'dismissed') => void;
  onOpenEvent: (event: MemoryEvent) => void;
}

export function ReviewView({
  events,
  faceGroups,
  proposedCategories,
  correctionRules,
  onConfirmEventType,
  onNameFaceGroup,
  onDecideCategory,
  onOpenEvent,
}: ReviewViewProps) {
  const [nameDrafts, setNameDrafts] = useState<Record<string, string>>({});

  const unsureEvents = events.filter((e) => e.needsReview);
  const unsureFaces = faceGroups.filter((f) => f.unsure || !f.confirmed);
  const pendingCategories = proposedCategories.filter((c) => c.status === 'pending');

  const totalPending = unsureEvents.length + unsureFaces.length + pendingCategories.length;

  return (
    <div className="space-y-8">
      <div>
        <h2 className="text-2xl sm:text-3xl font-semibold tracking-tight text-[var(--text)]">
          Unsure Review
        </h2>
        <p className="text-sm text-[var(--text-muted)] mt-1">
          Low-confidence items, unnamed face groups, and proposed open categories. Every correction saves a rule for similar items.
        </p>
      </div>

      {totalPending === 0 && (
        <div className="mn-card p-10 text-center space-y-2">
          <ShieldCheck className="h-8 w-8 text-[var(--teal)] mx-auto" />
          <h3 className="text-base font-semibold text-[var(--text)]">Review queue is clear</h3>
          <p className="text-sm text-[var(--text-muted)]">
            All uncertain classifications, face clusters, and category proposals have been resolved.
          </p>
        </div>
      )}

      {/* Proposed open categories */}
      {pendingCategories.length > 0 && (
        <section className="space-y-3">
          <h3 className="text-base font-semibold text-[var(--text)]">Proposed open categories</h3>
          <div className="space-y-3">
            {pendingCategories.map((cat) => (
              <div key={cat.id} className="mn-card p-5 flex flex-wrap items-center justify-between gap-4">
                <div className="space-y-1 min-w-0">
                  <div className="flex items-center gap-2 text-sm font-medium text-[var(--text)]">
                    <FolderPlus className="h-4 w-4 text-[var(--violet)]" />
                    <span>{cat.path.join(' › ')}</span>
                    <span className="text-xs font-mono tabular-nums text-[var(--text-muted)]">
                      · {cat.clusterSize} items
                    </span>
                  </div>
                  <p className="text-xs text-[var(--text-secondary)]">{cat.reason}</p>
                </div>
                <div className="flex items-center gap-2 shrink-0">
                  <button
                    type="button"
                    onClick={() => onDecideCategory(cat.id, 'dismissed')}
                    className="rounded-xl border border-[var(--border)] px-3.5 py-2 text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--text)]"
                  >
                    Dismiss
                  </button>
                  <button
                    type="button"
                    onClick={() => onDecideCategory(cat.id, 'accepted')}
                    className="rounded-xl bg-[var(--violet)] px-3.5 py-2 text-xs font-medium text-white hover:opacity-95"
                  >
                    Confirm category
                  </button>
                </div>
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Ambiguous face groups */}
      {unsureFaces.length > 0 && (
        <section className="space-y-3">
          <div>
            <h3 className="text-base font-semibold text-[var(--text)]">People awaiting naming</h3>
            <p className="text-xs text-[var(--text-muted)] mt-0.5">
              Mnemora prefers splitting one person into two groups over ever mixing two different people together.
            </p>
          </div>
          <div className="space-y-3">
            {unsureFaces.map((fg) => (
              <div key={fg.id} className="mn-card p-5 flex flex-wrap items-center justify-between gap-4">
                <div className="space-y-1 min-w-0">
                  <div className="flex items-center gap-2 text-sm font-medium text-[var(--text)]">
                    <UserCheck className="h-4 w-4 text-[var(--gold)]" />
                    <span>{fg.label}</span>
                    <span className="text-xs font-mono tabular-nums text-[var(--text-muted)]">
                      · margin {fg.similarityMargin.toFixed(2)} · {fg.eventIds.length} sighting
                    </span>
                  </div>
                  <p className="text-xs text-[var(--text-secondary)]">
                    Kept separate from other clusters because similarity margin was narrow.
                  </p>
                </div>
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    const v = (nameDrafts[fg.id] ?? '').trim();
                    if (v) onNameFaceGroup(fg.id, v);
                  }}
                  className="flex items-center gap-2"
                >
                  <label htmlFor={`fg-${fg.id}`} className="sr-only">
                    Name face group {fg.label}
                  </label>
                  <input
                    id={`fg-${fg.id}`}
                    value={nameDrafts[fg.id] ?? ''}
                    onChange={(e) => setNameDrafts((d) => ({ ...d, [fg.id]: e.target.value }))}
                    placeholder="Enter name…"
                    className="w-36 rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] px-3 py-1.5 text-xs text-[var(--text)] focus:border-[var(--violet)] focus:outline-none"
                  />
                  <button
                    type="submit"
                    className="rounded-xl bg-[var(--teal)] px-3.5 py-1.5 text-xs font-medium text-[#0B0D17]"
                  >
                    Name group
                  </button>
                </form>
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Low-confidence events */}
      {unsureEvents.length > 0 && (
        <section className="space-y-3">
          <h3 className="text-base font-semibold text-[var(--text)]">Low-confidence items</h3>
          <div className="space-y-3">
            {unsureEvents.map((ev) => {
              const suggestedType: ContentType = ev.tags.includes('receipt')
                ? 'receipt'
                : ev.contentType === 'art'
                  ? 'art'
                  : 'photo';
              return (
                <div key={ev.id} className="mn-card p-4 sm:p-5 flex flex-wrap items-center gap-4">
                  <button
                    type="button"
                    onClick={() => onOpenEvent(ev)}
                    className="h-16 w-20 rounded-xl overflow-hidden border border-[var(--border)] bg-[var(--bg-subtle)] shrink-0"
                  >
                    <MemoryThumb event={ev} compact className="h-full w-full" />
                  </button>
                  <div className="min-w-0 flex-1 space-y-1">
                    <div className="text-sm font-medium text-[var(--text)] truncate">{ev.screenTitle}</div>
                    <div className="text-xs text-[var(--text-muted)]">
                      {ev.app} · currently <span className="capitalize text-[var(--text-secondary)]">{ev.contentType}</span> ·{' '}
                      <span className="font-mono tabular-nums text-[var(--gold)]">
                        {Math.round(ev.confidence * 100)}%
                      </span>
                    </div>
                    {ev.reviewReason && (
                      <p className="text-xs text-[var(--text-secondary)]">{ev.reviewReason}</p>
                    )}
                  </div>
                  <div className="flex items-center gap-2 shrink-0">
                    <button
                      type="button"
                      onClick={() => onConfirmEventType(ev, suggestedType)}
                      className="inline-flex items-center gap-1.5 rounded-xl bg-[var(--violet)] px-3.5 py-2 text-xs font-medium text-white hover:opacity-95"
                    >
                      <Check className="h-3.5 w-3.5" />
                      Label as {suggestedType}
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        </section>
      )}

      {/* Active Layer 9 rules */}
      <section className="space-y-3 pt-4 border-t border-[var(--border)]">
        <h3 className="text-base font-semibold text-[var(--text)]">
          Learned correction rules ({correctionRules.length})
        </h3>
        {correctionRules.length === 0 ? (
          <p className="text-xs text-[var(--text-muted)]">
            No rules yet. Confirming or correcting any item above teaches Layer 9 to fix similar items automatically.
          </p>
        ) : (
          <div className="divide-y divide-[var(--border)] mn-card overflow-hidden">
            {correctionRules.map((rule) => (
              <div key={rule.id} className="px-4 py-3 flex flex-wrap items-center justify-between gap-2 text-xs">
                <span className="text-[var(--text)]">
                  Match <span className="font-medium">{rule.matchApp ?? 'Any app'}</span>
                  {rule.matchKeyword ? ` + "${rule.matchKeyword}"` : ''} →{' '}
                  <span className="text-[var(--teal)] font-medium">
                    {rule.targetType ?? rule.targetCategoryPath?.join(' › ')}
                  </span>
                </span>
                <span className="font-mono tabular-nums text-[var(--text-muted)]">
                  Applied {rule.appliedCount}×
                </span>
              </div>
            ))}
          </div>
        )}
      </section>
    </div>
  );
}
