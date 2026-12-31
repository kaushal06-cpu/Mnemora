import { useState, type FormEvent } from 'react';
import { Lock, Pause, Play, Plus, RotateCcw, Shield, Trash2 } from 'lucide-react';
import { estimateVaultSizeKb } from '../lib/storage';
import type { AppName, RetentionPolicy, VaultState } from '../lib/types';

interface PrivacyViewProps {
  vault: VaultState;
  onToggleCapture: () => void;
  onToggleAppLock: () => void;
  onChangeRetention: (policy: RetentionPolicy) => void;
  onChangeStorageLimit: (mb: number) => void;
  onAddExclusion: (pattern: string, kind: 'app' | 'site') => void;
  onToggleExclusion: (id: string) => void;
  onDeleteByApp: (app: AppName) => number;
  onDeleteBySite: (site: string) => number;
  onDeleteOlderThan: (days: number) => number;
  onClearAll: () => void;
  onResetSample: () => void;
  onReopenOnboarding: () => void;
}

export function PrivacyView({
  vault,
  onToggleCapture,
  onToggleAppLock,
  onChangeRetention,
  onChangeStorageLimit,
  onAddExclusion,
  onToggleExclusion,
  onDeleteByApp,
  onDeleteBySite,
  onDeleteOlderThan,
  onClearAll,
  onResetSample,
  onReopenOnboarding,
}: PrivacyViewProps) {
  const [newPattern, setNewPattern] = useState('');
  const [newKind, setNewKind] = useState<'app' | 'site'>('app');
  const [siteToDelete, setSiteToDelete] = useState('');
  const [appToDelete, setAppToDelete] = useState<AppName>('Pinterest');
  const [feedback, setFeedback] = useState('');

  const sizeKb = estimateVaultSizeKb(vault);
  const usedApps = Array.from(new Set(vault.events.map((e) => e.app))).sort();

  function handleAddExclusion(e: FormEvent) {
    e.preventDefault();
    if (!newPattern.trim()) return;
    onAddExclusion(newPattern.trim(), newKind);
    setNewPattern('');
    setFeedback(`Added exclusion rule for "${newPattern.trim()}".`);
  }

  return (
    <div className="space-y-8">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 className="text-2xl sm:text-3xl font-semibold tracking-tight text-[var(--text)]">
            Privacy Centre
          </h2>
          <p className="text-sm text-[var(--text-muted)] mt-1">
            No hidden mode, cloud backup disabled, and full cascading deletion of thumbnails, labels, and graph links.
          </p>
        </div>

        <button
          type="button"
          onClick={onToggleCapture}
          className={`inline-flex items-center gap-2 rounded-xl border px-4 py-2 text-sm font-medium transition-colors whitespace-nowrap shrink-0 ${
            vault.capturing
              ? 'border-[var(--border-strong)] bg-[var(--surface)] text-[var(--text)]'
              : 'border-[var(--teal)] bg-[var(--teal-soft)] text-[var(--teal)]'
          }`}
        >
          {vault.capturing ? <Pause className="h-4 w-4" /> : <Play className="h-4 w-4" />}
          {vault.capturing ? 'Pause capture' : 'Resume capture'}
        </button>
      </div>

      {feedback && (
        <div className="rounded-xl border border-[var(--teal)]/40 bg-[var(--teal-soft)] px-4 py-2.5 text-xs text-[var(--text)]">
          {feedback}
        </div>
      )}

      {/* Security & Storage Summary */}
      <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
        <div className="mn-card p-5 space-y-2">
          <div className="flex items-center gap-2 text-xs text-[var(--text-muted)]">
            <Lock className="h-4 w-4 text-[var(--gold)]" />
            <span>Encryption &amp; Lock</span>
          </div>
          <div className="text-base font-semibold text-[var(--text)]">Android Keystore / SQLCipher target</div>
          <p className="text-xs text-[var(--text-secondary)]">
            Web preview stores records strictly in browser localStorage with zero cloud backup.
          </p>
          <button
            type="button"
            onClick={onToggleAppLock}
            className="text-xs font-medium text-[var(--violet)] pt-1"
          >
            App lock preference: {vault.appLockEnabled ? 'Enabled (PIN / biometric)' : 'Off'}
          </button>
        </div>

        <div className="mn-card p-5 space-y-2">
          <div className="flex items-center gap-2 text-xs text-[var(--text-muted)]">
            <Shield className="h-4 w-4 text-[var(--teal)]" />
            <span>Auto-delete retention</span>
          </div>
          <select
            aria-label="Auto-delete retention policy"
            value={String(vault.retentionDays)}
            onChange={(e) => {
              const v = e.target.value;
              onChangeRetention(v === 'never' ? 'never' : (Number(v) as 30 | 90 | 365));
            }}
            className="w-full rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] px-3 py-2 text-sm text-[var(--text)]"
          >
            <option value="30">Delete after 30 days</option>
            <option value="90">Delete after 90 days</option>
            <option value="365">Delete after 365 days</option>
            <option value="never">Keep until manually deleted</option>
          </select>
          <p className="text-xs text-[var(--text-muted)]">
            Purges events plus derived thumbnails, embeddings, and graph edges.
          </p>
        </div>

        <div className="mn-card p-5 space-y-2">
          <div className="text-xs text-[var(--text-muted)]">Storage limit</div>
          <div className="text-base font-semibold text-[var(--text)] font-mono tabular-nums">
            {sizeKb} KB / {vault.storageLimitMb} MB
          </div>
          <input
            aria-label="Maximum storage limit in megabytes"
            type="range"
            min={128}
            max={2048}
            step={128}
            value={vault.storageLimitMb}
            onChange={(e) => onChangeStorageLimit(Number(e.target.value))}
            className="w-full accent-[var(--violet)]"
          />
          <p className="text-xs text-[var(--text-muted)]">Cloud backup: permanently off.</p>
        </div>
      </div>

      {/* Excluded apps & sites */}
      <section className="mn-card p-6 space-y-4">
        <div>
          <h3 className="text-base font-semibold text-[var(--text)]">Excluded apps &amp; sites</h3>
          <p className="text-xs text-[var(--text-muted)] mt-0.5">
            Sensitive categories are locked ON by default. Screens that block capture (FLAG_SECURE) are always respected.
          </p>
        </div>

        <div className="divide-y divide-[var(--border)]">
          {vault.exclusions.map((rule) => (
            <div key={rule.id} className="flex items-center justify-between gap-4 py-3 text-sm">
              <div className="min-w-0">
                <div className="font-medium text-[var(--text)]">{rule.pattern}</div>
                <div className="text-xs text-[var(--text-muted)] capitalize">
                  {rule.kind} · {rule.category.replace('_', ' ')}
                  {rule.lockedDefault ? ' · Locked default' : ''}
                </div>
              </div>
              <button
                type="button"
                disabled={rule.lockedDefault}
                onClick={() => onToggleExclusion(rule.id)}
                className={`rounded-lg px-3 py-1 text-xs font-medium border ${
                  rule.enabled
                    ? 'border-[var(--teal)]/40 bg-[var(--teal-soft)] text-[var(--teal)]'
                    : 'border-[var(--border)] text-[var(--text-muted)]'
                } disabled:opacity-70`}
              >
                {rule.enabled ? 'Excluded' : 'Allowed'}
              </button>
            </div>
          ))}
        </div>

        <form onSubmit={handleAddExclusion} className="flex flex-wrap gap-2 pt-2 border-t border-[var(--border)]">
          <select
            aria-label="Exclusion rule type"
            value={newKind}
            onChange={(e) => setNewKind(e.target.value as 'app' | 'site')}
            className="rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] px-3 py-2 text-xs text-[var(--text)]"
          >
            <option value="app">App</option>
            <option value="site">Site</option>
          </select>
          <input
            value={newPattern}
            onChange={(e) => setNewPattern(e.target.value)}
            placeholder="Add app or domain (e.g. bank.example)"
            className="flex-1 min-w-[200px] rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] px-3 py-2 text-xs text-[var(--text)] focus:border-[var(--violet)] focus:outline-none"
          />
          <button
            type="submit"
            className="inline-flex items-center gap-1.5 rounded-xl bg-[var(--violet)] px-4 py-2 text-xs font-medium text-white"
          >
            <Plus className="h-3.5 w-3.5" />
            Exclude
          </button>
        </form>
      </section>

      {/* Cascading Delete Controls */}
      <section className="mn-card p-6 space-y-4">
        <div>
          <h3 className="text-base font-semibold text-[var(--text)]">Delete data</h3>
          <p className="text-xs text-[var(--text-muted)] mt-0.5">
            Deletion removes matching records plus any unreferenced unique images, face references, and graph edges.
          </p>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
          <div className="space-y-2">
            <label htmlFor="del-app" className="text-xs font-medium text-[var(--text-secondary)]">
              Delete by app
            </label>
            <div className="flex gap-2">
              <select
                id="del-app"
                value={appToDelete}
                onChange={(e) => setAppToDelete(e.target.value as AppName)}
                className="flex-1 rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] px-3 py-2 text-xs text-[var(--text)]"
              >
                {usedApps.length === 0 ? (
                  <option value="Pinterest">No apps</option>
                ) : (
                  usedApps.map((a) => <option key={a} value={a}>{a}</option>)
                )}
              </select>
              <button
                type="button"
                onClick={() => {
                  const n = onDeleteByApp(appToDelete);
                  setFeedback(`Deleted ${n} event(s) and derived links from ${appToDelete}.`);
                }}
                className="rounded-xl border border-[var(--danger)]/40 bg-[var(--danger-soft)] px-3 py-2 text-xs font-medium text-[var(--danger)]"
              >
                Delete
              </button>
            </div>
          </div>

          <div className="space-y-2">
            <label htmlFor="del-site" className="text-xs font-medium text-[var(--text-secondary)]">
              Delete by site substring
            </label>
            <div className="flex gap-2">
              <input
                id="del-site"
                value={siteToDelete}
                onChange={(e) => setSiteToDelete(e.target.value)}
                placeholder="e.g. reddit.com"
                className="flex-1 min-w-0 rounded-xl border border-[var(--border)] bg-[var(--bg-subtle)] px-3 py-2 text-xs text-[var(--text)]"
              />
              <button
                type="button"
                onClick={() => {
                  const n = onDeleteBySite(siteToDelete);
                  setFeedback(`Deleted ${n} event(s) matching "${siteToDelete || '—'}".`);
                  setSiteToDelete('');
                }}
                className="rounded-xl border border-[var(--danger)]/40 bg-[var(--danger-soft)] px-3 py-2 text-xs font-medium text-[var(--danger)]"
              >
                Delete
              </button>
            </div>
          </div>

          <div className="space-y-2">
            <div className="text-xs font-medium text-[var(--text-secondary)]">Delete by time range</div>
            <button
              type="button"
              onClick={() => {
                const n = onDeleteOlderThan(3);
                setFeedback(`Deleted ${n} event(s) older than 3 days.`);
              }}
              className="w-full rounded-xl border border-[var(--danger)]/40 bg-[var(--danger-soft)] px-3 py-2 text-xs font-medium text-[var(--danger)]"
            >
              Delete older than 3 days
            </button>
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 pt-4 border-t border-[var(--border)]">
          <div className="flex flex-wrap items-center gap-3">
            <button
              type="button"
              onClick={onReopenOnboarding}
              className="rounded-xl border border-[var(--border)] px-3.5 py-2 text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--text)]"
            >
              Review onboarding permissions
            </button>
            <button
              type="button"
              onClick={() => {
                onResetSample();
                setFeedback('Sample memory vault restored.');
              }}
              className="inline-flex items-center gap-1.5 rounded-xl border border-[var(--border)] px-3.5 py-2 text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--text)]"
            >
              <RotateCcw className="h-3.5 w-3.5" />
              Restore sample vault
            </button>
          </div>

          <button
            type="button"
            onClick={() => {
              onClearAll();
              setFeedback('Cleared all events, unique images, face groups, and derived links.');
            }}
            className="inline-flex items-center gap-1.5 rounded-xl bg-[var(--danger-soft)] border border-[var(--danger)]/40 px-4 py-2 text-xs font-medium text-[var(--danger)]"
          >
            <Trash2 className="h-3.5 w-3.5" />
            Erase entire vault
          </button>
        </div>
      </section>
    </div>
  );
}
