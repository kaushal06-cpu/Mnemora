import { Check, Lock, ShieldCheck, Smartphone } from 'lucide-react';
import { MemoryKnotLogo } from './MemoryKnotLogo';
import type { LogoVariant, VaultState } from '../lib/types';

interface OnboardingModalProps {
  permissions: VaultState['permissions'];
  logoVariant: LogoVariant;
  onTogglePermission: (key: keyof VaultState['permissions']) => void;
  onComplete: () => void;
}

const PERMISSION_ITEMS: {
  key: keyof VaultState['permissions'];
  title: string;
  plain: string;
  androidApi: string;
}[] = [
  {
    key: 'usageAccess',
    title: 'App usage history',
    plain: 'Know which app was open, when it started, and how long you spent in it.',
    androidApi: 'UsageStatsManager',
  },
  {
    key: 'screenReading',
    title: 'Screen text & snapshots',
    plain: 'Read visible titles, search boxes, and save a cropped snapshot when the screen changes meaningfully.',
    androidApi: 'AccessibilityService',
  },
  {
    key: 'mediaIndex',
    title: 'Photos, screenshots & files',
    plain: 'Index new downloads, screenshots, and gallery photos so opened images link back to their real folder.',
    androidApi: 'MediaStore',
  },
  {
    key: 'notifications',
    title: 'Persistent capture indicator',
    plain: 'Always show a quiet notification with a one-tap Pause while capture is active. No hidden mode.',
    androidApi: 'Foreground notification',
  },
];

export function OnboardingModal({
  permissions,
  logoVariant,
  onTogglePermission,
  onComplete,
}: OnboardingModalProps) {
  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/65 backdrop-blur-md p-4 overflow-y-auto"
      role="dialog"
      aria-modal="true"
      aria-labelledby="onboarding-title"
    >
      <div className="mn-card w-full max-w-2xl p-6 sm:p-8 shadow-2xl my-auto">
        <div className="flex items-center gap-4 mb-6">
          <MemoryKnotLogo variant={logoVariant} size={52} animated />
          <div>
            <h1 id="onboarding-title" className="text-2xl sm:text-3xl font-semibold tracking-tight text-[var(--text)]">
              Welcome to Mnemora
            </h1>
            <p className="text-sm text-[var(--text-secondary)] mt-1">
              A private memory for one person — kept on your own device, never hidden.
            </p>
          </div>
        </div>

        <p className="text-sm leading-relaxed text-[var(--text-secondary)] mb-5">
          Mnemora only remembers what happens after you turn capture on. It cannot recover yesterday’s activity from before installation. Banking apps, password managers, authenticators, incognito tabs, and password fields are excluded by default.
        </p>

        <div className="mb-5 rounded-2xl border border-[var(--border)] bg-[var(--bg-subtle)] p-4 flex items-start gap-3">
          <Smartphone className="h-4 w-4 text-[var(--teal)] mt-0.5 shrink-0" />
          <div className="text-xs leading-relaxed text-[var(--text-secondary)]">
            <span className="font-medium text-[var(--text)]">Interactive web edition:</span> browsers cannot capture other apps automatically. In this workspace you can explore the full design, Memory Knot identity, live SHA-256 &amp; perceptual-hash image imports, explainable Memory Graph, grounded Ask queries, and the Android Phase 0–7 engineering plan.
          </div>
        </div>

        <div className="divide-y divide-[var(--border)] border-y border-[var(--border)] mb-6">
          {PERMISSION_ITEMS.map((item) => {
            const enabled = permissions[item.key];
            return (
              <div key={item.key} className="flex items-center justify-between gap-4 py-3.5">
                <div className="min-w-0">
                  <div className="flex items-center gap-2">
                    <span className="text-sm font-medium text-[var(--text)]">{item.title}</span>
                    <span className="text-xs text-[var(--text-muted)] font-mono hidden sm:inline">
                      · {item.androidApi}
                    </span>
                  </div>
                  <p className="text-xs text-[var(--text-muted)] mt-0.5 leading-relaxed">
                    {item.plain}
                  </p>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={enabled}
                  aria-label={`Toggle ${item.title}`}
                  onClick={() => onTogglePermission(item.key)}
                  className={`relative h-7 w-12 shrink-0 rounded-full border transition-colors ${
                    enabled
                      ? 'bg-[var(--violet)] border-[var(--violet)]'
                      : 'bg-[var(--bg-subtle)] border-[var(--border-strong)]'
                  }`}
                >
                  <span
                    className={`block h-5 w-5 rounded-full bg-white shadow transition-transform ${
                      enabled ? 'translate-x-6' : 'translate-x-0.5'
                    }`}
                  />
                </button>
              </div>
            );
          })}
        </div>

        <div className="flex flex-wrap items-center justify-between gap-4">
          <div className="flex items-center gap-4 text-xs text-[var(--text-muted)]">
            <span className="flex items-center gap-1.5">
              <Lock className="h-3.5 w-3.5 text-[var(--gold)]" />
              Local-only storage
            </span>
            <span className="flex items-center gap-1.5">
              <ShieldCheck className="h-3.5 w-3.5 text-[var(--teal)]" />
              Default exclusions locked
            </span>
          </div>
          <button
            type="button"
            onClick={onComplete}
            className="inline-flex items-center gap-2 rounded-xl bg-[var(--violet)] px-5 py-2.5 text-sm font-medium text-white hover:opacity-95 transition-opacity whitespace-nowrap shrink-0"
          >
            <Check className="h-4 w-4" />
            Enter Mnemora
          </button>
        </div>
      </div>
    </div>
  );
}
