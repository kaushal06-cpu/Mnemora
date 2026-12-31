import { useRef, useState } from 'react';
import {
  REMEMBRANCE_STUDIES,
  RemembranceStringLogo,
  buildRemembranceSvgMarkup,
} from './RemembranceStringLogo';
import type { LogoStudy, VaultState } from '../lib/types';

interface LoomSettingsViewProps {
  vault: VaultState;
  nightMode: boolean;
  onToggleNightMode: () => void;
  onSelectLogoStudy: (study: LogoStudy) => void;
  onForgetLast15Min: () => void;
  onEraseVault: () => void;
  onRestoreBackup: (parsed: VaultState) => void;
  onReportError: (msg: string) => void;
}

const PHASE_PROOF = [
  { phase: 'Phase 0', scope: 'Android shell, no INTERNET permission, SQLCipher vault', status: 'Scaffolded in android/' },
  { phase: 'Phase 1', scope: 'UsageStatsManager + MediaStore real importer', status: 'Needs phone test' },
  { phase: 'Phase 2', scope: 'AccessibilityService + 11 app adapters + gap logging', status: 'Needs phone test' },
  { phase: 'Phase 3', scope: 'On-device image hash & face safety rule', status: 'Pure JVM tested only' },
  { phase: 'Phase 4', scope: 'Local QuestionParser & Compare/Decide intent', status: 'Pure JVM tested only' },
  { phase: 'Phase 5', scope: 'Share target, Quick Settings tile, Loom Compose UI', status: 'Scaffolded in android/' },
];

const PERMISSION_REALITY = [
  {
    name: 'Usage Access',
    browser: 'Blocked by browsers',
    android: 'UsageStatsManager (user enables in Settings)',
  },
  {
    name: 'Accessibility & Screen Text',
    browser: 'Blocked by browsers',
    android: 'AccessibilityService + Allow restricted settings',
  },
  {
    name: 'Media & Folders',
    browser: 'Manual file picker only',
    android: 'MediaStore + Storage Access Framework',
  },
  {
    name: 'Battery Exemption',
    browser: 'Not applicable',
    android: 'Requested so Android stops killing capture',
  },
  {
    name: 'Offline Vault',
    browser: 'IndexedDB (this preview)',
    android: 'SQLCipher encrypted SQLite (no INTERNET permission)',
  },
];

export function LoomSettingsView({
  vault,
  nightMode,
  onToggleNightMode,
  onSelectLogoStudy,
  onForgetLast15Min,
  onEraseVault,
  onRestoreBackup,
  onReportError,
}: LoomSettingsViewProps) {
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const [confirmErase, setConfirmErase] = useState(false);

  function downloadSvg(study: LogoStudy) {
    const markup = buildRemembranceSvgMarkup(study);
    const blob = new Blob([markup], { type: 'image/svg+xml;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `mnemora-remembrance-string-${study}.svg`;
    a.click();
    URL.revokeObjectURL(url);
  }

  function exportBackup() {
    const blob = new Blob([JSON.stringify(vault, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `mnemora-backup-${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
  }

  async function handleImportFile(file: File) {
    try {
      const text = await file.text();
      const parsed = JSON.parse(text) as VaultState;
      if (!parsed || !Array.isArray(parsed.events) || !Array.isArray(parsed.images)) {
        onReportError('Backup file is not a valid Mnemora JSON export.');
        return;
      }
      onRestoreBackup(parsed);
    } catch {
      onReportError('Could not read backup JSON file.');
    }
  }

  return (
    <div className="space-y-10 max-w-4xl">
      <header className="pb-5 loom-stitch-rule flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-3xl sm:text-4xl text-[var(--cloth-ink)]">Settings</h1>
          <p className="text-sm text-[var(--cloth-ink-muted)] mt-1">
            Appearance, Remembrance String mark studies, real Android limits, and your vault data.
          </p>
        </div>
        <button
          type="button"
          onClick={onToggleNightMode}
          className="border border-[var(--cloth-ink-muted)] px-4 py-2 text-sm text-[var(--cloth-ink)] hover:border-[var(--madder)]"
        >
          {nightMode ? 'Switch to Day silk (#E4E7E4)' : 'Switch to Night indigo (#222E57)'}
        </button>
      </header>

      {/* Remembrance String — 3 hand-drawn studies */}
      <section className="space-y-5">
        <div className="space-y-1">
          <h2 className="font-display text-2xl text-[var(--cloth-ink)]">The Remembrance String — 3 line studies</h2>
          <p className="text-sm text-[var(--cloth-ink-soft)]">
            Single solid madder thread (#A3342B) forming a subtle lowercase m with one knockout over/under crossing. No gradients, sparkles, dots, brains, or robots.
          </p>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-5">
          {REMEMBRANCE_STUDIES.map((study) => {
            const active = vault.logoStudy === study.id;
            return (
              <div
                key={study.id}
                className={`p-4 space-y-4 loom-swatch ${active ? 'border-[var(--madder)] border-solid border-2' : ''}`}
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="font-display text-lg text-[var(--cloth-ink)]">{study.name}</div>
                  {active && <span className="text-xs text-[var(--madder)] font-medium">Selected</span>}
                </div>

                {/* Day silk + Night indigo side by side */}
                <div className="grid grid-cols-2 gap-2">
                  <div className="bg-[#E4E7E4] p-4 flex flex-col items-center gap-1 border border-[var(--stitch-soft)]">
                    <RemembranceStringLogo study={study.id} size={56} color="#A3342B" knockoutColor="#E4E7E4" />
                    <span className="text-[11px] text-[#1E2A52]">Day silk</span>
                  </div>
                  <div className="bg-[#222E57] p-4 flex flex-col items-center gap-1">
                    <RemembranceStringLogo study={study.id} size={56} color="#CF5B52" knockoutColor="#222E57" />
                    <span className="text-[11px] text-[#E9ECE6]">Night indigo</span>
                  </div>
                </div>

                {/* 48 px & monochrome test */}
                <div className="flex items-center justify-between px-2 py-2 bg-[var(--cloth-surface)]">
                  <div className="flex items-center gap-2">
                    <RemembranceStringLogo study={study.id} size={48} color="#A3342B" knockoutColor="var(--cloth-surface)" />
                    <span className="text-xs text-[var(--cloth-ink-muted)]">48 px</span>
                  </div>
                  <div className="flex items-center gap-2">
                    <RemembranceStringLogo study={study.id} size={32} color="var(--cloth-ink)" knockoutColor="var(--cloth-surface)" />
                    <span className="text-xs text-[var(--cloth-ink-muted)]">Mono</span>
                  </div>
                </div>

                <p className="text-xs leading-relaxed text-[var(--cloth-ink-soft)]">{study.note}</p>

                <div className="flex items-center justify-between gap-2 pt-1">
                  <button
                    type="button"
                    onClick={() => onSelectLogoStudy(study.id)}
                    className={`px-3 py-1.5 text-xs font-medium ${
                      active
                        ? 'bg-[var(--cloth-ink)] text-[var(--cloth-bg)]'
                        : 'bg-[var(--madder)] text-[#E9ECE6] hover:opacity-90'
                    }`}
                  >
                    {active ? 'Active mark' : 'Use this study'}
                  </button>
                  <button
                    type="button"
                    onClick={() => downloadSvg(study.id)}
                    className="text-xs border-b border-[var(--cloth-ink-muted)] text-[var(--cloth-ink-soft)] hover:text-[var(--cloth-ink)]"
                  >
                    Download SVG
                  </button>
                </div>
              </div>
            );
          })}
        </div>
      </section>

      {/* Honest permission reality */}
      <section className="space-y-4 pt-4 loom-stitch-top">
        <div className="space-y-1">
          <h2 className="font-display text-2xl text-[var(--cloth-ink)]">Browser preview vs. Android app</h2>
          <p className="text-sm text-[var(--cloth-ink-soft)]">
            No fake switches are shown here. A browser cannot inspect other apps, so automatic tracking only lives inside the native Kotlin project in <span className="font-medium">android/</span>.
          </p>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm border-collapse">
            <thead>
              <tr className="loom-stitch-rule text-[var(--cloth-ink-muted)]">
                <th className="py-2.5 pr-4 font-medium">Capability</th>
                <th className="py-2.5 pr-4 font-medium">Web preview</th>
                <th className="py-2.5 font-medium">Native Android app</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[var(--stitch-soft)]">
              {PERMISSION_REALITY.map((row) => (
                <tr key={row.name}>
                  <td className="py-2.5 pr-4 font-medium text-[var(--cloth-ink)]">{row.name}</td>
                  <td className="py-2.5 pr-4 text-[var(--cloth-ink-muted)]">{row.browser}</td>
                  <td className="py-2.5 text-[var(--cloth-ink-soft)]">{row.android}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>

      {/* Phase 0–5 Android proof table */}
      <section className="space-y-4 pt-4 loom-stitch-top">
        <h2 className="font-display text-2xl text-[var(--cloth-ink)]">Android build &amp; proof checklist</h2>
        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm border-collapse">
            <thead>
              <tr className="loom-stitch-rule text-[var(--cloth-ink-muted)]">
                <th className="py-2 pr-4 font-medium">Phase</th>
                <th className="py-2 pr-4 font-medium">Scope</th>
                <th className="py-2 font-medium">Honest status</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[var(--stitch-soft)]">
              {PHASE_PROOF.map((p) => (
                <tr key={p.phase}>
                  <td className="py-2 pr-4 font-medium text-[var(--cloth-ink)]">{p.phase}</td>
                  <td className="py-2 pr-4 text-[var(--cloth-ink-soft)]">{p.scope}</td>
                  <td className="py-2 text-[var(--cloth-ink-muted)]">{p.status}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <p className="text-xs text-[var(--cloth-ink-muted)]">
          This cloud container has no Android SDK, Gradle runner, emulator, or USB phone, so APK builds and on-device capture tests must be run in Android Studio on your computer.
        </p>
      </section>

      {/* Three questions before Android refinement */}
      <section className="loom-swatch p-5 space-y-2 text-sm">
        <h2 className="font-display text-xl text-[var(--cloth-ink)]">Three details needed for your phone build</h2>
        <p className="text-[var(--cloth-ink-soft)]">
          Before tailoring the Android app adapters and on-device OCR/model choices, reply with:
        </p>
        <ul className="list-disc pl-5 space-y-1 text-[var(--cloth-ink)]">
          <li>Your exact phone model (OEM battery rules differ between Pixel, Samsung, OnePlus, Xiaomi).</li>
          <li>Your Android version (minimum supported is Android 11 / API 30).</li>
          <li>The languages you read and search in (for on-device OCR and question parsing).</li>
        </ul>
      </section>

      {/* Backup, exclusions & erasure */}
      <section className="space-y-4 pt-4 loom-stitch-top">
        <h2 className="font-display text-2xl text-[var(--cloth-ink)]">Default exclusions &amp; vault control</h2>
        <ul className="divide-y divide-[var(--stitch-soft)] text-sm">
          {vault.exclusions.map((rule) => (
            <li key={rule.id} className="py-2.5 flex items-center justify-between gap-4">
              <span className="text-[var(--cloth-ink)]">{rule.pattern}</span>
              <span className="text-xs text-[var(--verdigris)] font-medium">
                {rule.enabled ? 'Excluded by default' : 'Allowed'}
              </span>
            </li>
          ))}
        </ul>

        <div className="flex flex-wrap items-center gap-3 pt-2">
          <button
            type="button"
            onClick={exportBackup}
            className="border border-[var(--cloth-ink-muted)] px-4 py-2 text-sm text-[var(--cloth-ink)] hover:border-[var(--cloth-ink)]"
          >
            Export JSON backup
          </button>
          <button
            type="button"
            onClick={() => fileInputRef.current?.click()}
            className="border border-[var(--cloth-ink-muted)] px-4 py-2 text-sm text-[var(--cloth-ink)] hover:border-[var(--cloth-ink)]"
          >
            Restore JSON backup
          </button>
          <input
            ref={fileInputRef}
            type="file"
            accept="application/json"
            className="hidden"
            onChange={(e) => {
              const f = e.target.files?.[0];
              if (f) void handleImportFile(f);
              e.target.value = '';
            }}
          />
          <button
            type="button"
            onClick={onForgetLast15Min}
            className="border border-[var(--madder)] px-4 py-2 text-sm text-[var(--madder)] hover:bg-[var(--madder-wash)]"
          >
            Forget last 15 min
          </button>
          {!confirmErase ? (
            <button
              type="button"
              onClick={() => setConfirmErase(true)}
              className="text-sm text-[var(--madder)] border-b border-[var(--madder)] pb-0.5 ml-2"
            >
              Erase all vault records
            </button>
          ) : (
            <div className="flex items-center gap-2 ml-2">
              <span className="text-xs text-[var(--madder)]">Confirm full wipe?</span>
              <button
                type="button"
                onClick={() => {
                  setConfirmErase(false);
                  onEraseVault();
                }}
                className="bg-[var(--madder)] text-[#E9ECE6] px-3 py-1.5 text-xs font-medium"
              >
                Erase now
              </button>
              <button
                type="button"
                onClick={() => setConfirmErase(false)}
                className="text-xs text-[var(--cloth-ink-muted)]"
              >
                Cancel
              </button>
            </div>
          )}
        </div>
      </section>
    </div>
  );
}
