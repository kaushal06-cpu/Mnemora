import { Check, Download, Smartphone, TriangleAlert } from 'lucide-react';
import { buildMemoryKnotSvgString, LOGO_CONCEPTS, MemoryKnotLogo } from './MemoryKnotLogo';
import type { LogoVariant } from '../lib/types';

interface PlanLogoViewProps {
  logoVariant: LogoVariant;
  onSelectLogo: (variant: LogoVariant) => void;
}

const PHASES = [
  { p: '0', title: 'Feasibility test', scope: 'Screenshots, OCR, gallery matching, and on-device model speed', done: 'Short report confirms what works reliably on your phone' },
  { p: '1', title: 'Encrypted core', scope: 'SQLCipher + vector check, UsageStatsManager, MediaStore, timeline, pause & delete', done: 'Yesterday’s apps & new files appear; deletion leaves nothing behind' },
  { p: '2', title: 'Screen & adapters', scope: 'AccessibilityService capture plus adapters for 10 target apps', done: 'Opened images appear with app, time, and saved snapshot' },
  { p: '3', title: 'Classification 1–6', scope: 'SHA-256, perceptual hash, embeddings, OCR, layout, face clustering', done: 'Measured report on ~300 labelled images (no merged people)' },
  { p: '4', title: 'Search & Ask', scope: 'Local-zone structured query, full-text + vector hybrid, source cards', done: 'Every example question in Section 1 returns verified sources' },
  { p: '5', title: 'Deep vision & learning', scope: 'On-device VLM captions, open category proposals, correction rules', done: 'Your corrections visibly improve similar items' },
  { p: '6', title: 'Memory Graph', scope: '50-node neighborhood explorer, time slider, accessible list view', done: 'Every link explains why two items are connected and its evidence' },
  { p: '7', title: 'Craft & tuning', scope: 'Final UI, Memory Knot adaptive icon, battery & scrolling polish', done: 'Full day of use with smooth 50k-item scrolling and low drain' },
];

const RISKS = [
  'Android accessibility & screenshot limits: Google Play restricts broad AccessibilityService use, so Mnemora is best sideloaded as a personal APK.',
  'OEM battery killers: Xiaomi, Samsung, Oppo, and OnePlus may terminate background capture services unless exempted manually.',
  'SQLCipher + vector index compatibility: verify native extension builds (e.g. sqlite-vec) linked cleanly against SQLCipher on arm64-v8a during Phase 0.',
  'Hidden source URLs: Instagram, Telegram, and X rarely expose exact post URLs on screen, so fallback context is app + account/chat + time + cropped snapshot.',
  'On-device model trade-offs: SigLIP 2 vs MobileCLIP memory/latency must be measured on your exact SoC before locking Phase 3.',
];

export function PlanLogoView({ logoVariant, onSelectLogo }: PlanLogoViewProps) {
  function handleDownloadSvg(variant: LogoVariant) {
    const svg = buildMemoryKnotSvgString(variant);
    const blob = new Blob([svg], { type: 'image/svg+xml;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `mnemora-memory-knot-${variant}.svg`;
    a.click();
    URL.revokeObjectURL(url);
  }

  return (
    <div className="space-y-10">
      {/* Logo Studio */}
      <section className="space-y-5">
        <div>
          <h2 className="text-2xl sm:text-3xl font-semibold tracking-tight text-[var(--text)]">
            Memory Knot Identity
          </h2>
          <p className="text-sm text-[var(--text-muted)] mt-1">
            Three original SVG concepts: one continuous M-ribbon passing through saw, saved, and recalled points with a single warm gold spark. Select one to apply it live across Mnemora.
          </p>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
          {LOGO_CONCEPTS.map((concept) => {
            const active = logoVariant === concept.id;
            return (
              <div
                key={concept.id}
                className={`p-5 flex flex-col justify-between gap-4 transition-colors ${
                  active ? 'mn-gradient-border' : 'mn-card'
                }`}
              >
                <div className="space-y-4">
                  {/* Dark + Light preview */}
                  <div className="grid grid-cols-2 gap-2.5">
                    <div className="h-24 rounded-xl bg-[#0B0D17] border border-white/10 flex items-center justify-center">
                      <MemoryKnotLogo variant={concept.id} size={56} />
                    </div>
                    <div className="h-24 rounded-xl bg-[#F4F5FA] border border-black/10 flex items-center justify-center">
                      <MemoryKnotLogo variant={concept.id} size={56} />
                    </div>
                  </div>

                  {/* 48px + monochrome + adaptive icon row */}
                  <div className="flex items-center justify-between gap-3 px-1">
                    <div className="flex items-center gap-2 text-[11px] text-[var(--text-muted)]">
                      <div className="h-12 w-12 rounded-2xl bg-[#151826] border border-white/10 flex items-center justify-center" title="Android adaptive icon">
                        <MemoryKnotLogo variant={concept.id} size={32} />
                      </div>
                      <div className="h-12 w-12 rounded-full bg-[var(--bg-subtle)] border border-[var(--border)] flex items-center justify-center" title="Monochrome themed icon">
                        <MemoryKnotLogo variant={concept.id} size={28} monochrome monoColor="var(--text)" />
                      </div>
                    </div>
                    <span className="text-[11px] font-mono text-[var(--text-muted)]">48 px test</span>
                  </div>

                  <div>
                    <h3 className="text-base font-semibold text-[var(--text)]">{concept.name}</h3>
                    <p className="text-xs text-[var(--text-secondary)] mt-1 leading-relaxed">{concept.note}</p>
                  </div>
                </div>

                <div className="flex items-center justify-between gap-2 pt-3 border-t border-[var(--border)]">
                  <button
                    type="button"
                    onClick={() => onSelectLogo(concept.id)}
                    className={`inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-medium transition-colors ${
                      active
                        ? 'bg-[var(--violet)] text-white'
                        : 'border border-[var(--border-strong)] text-[var(--text)] hover:border-[var(--violet)]'
                    }`}
                  >
                    {active && <Check className="h-3.5 w-3.5" />}
                    {active ? 'Active mark' : 'Use this mark'}
                  </button>
                  <button
                    type="button"
                    onClick={() => handleDownloadSvg(concept.id)}
                    aria-label={`Download ${concept.name} SVG`}
                    className="inline-flex items-center gap-1.5 rounded-xl border border-[var(--border)] px-3 py-2 text-xs text-[var(--text-secondary)] hover:text-[var(--text)]"
                  >
                    <Download className="h-3.5 w-3.5" />
                    SVG
                  </button>
                </div>
              </div>
            );
          })}
        </div>

        {/* Wordmark preview */}
        <div className="mn-card p-6 flex flex-wrap items-center justify-between gap-6">
          <div className="flex items-center gap-3.5">
            <MemoryKnotLogo variant={logoVariant} size={44} />
            <span className="font-display text-2xl font-semibold tracking-tight text-[var(--text)]">
              Mnemora
            </span>
          </div>
          <div className="text-xs text-[var(--text-muted)]">
            Sora SemiBold wordmark · Violet <span className="font-mono text-[#7C6CFF]">#7C6CFF</span> → Teal{' '}
            <span className="font-mono text-[#35D6C8]">#35D6C8</span> · Gold spark{' '}
            <span className="font-mono text-[#E8C27A]">#E8C27A</span>
          </div>
        </div>
      </section>

      {/* Honest platform status & questions */}
      <section className="grid grid-cols-1 lg:grid-cols-12 gap-5 items-stretch">
        <div className="lg:col-span-7 mn-card p-6 space-y-4">
          <div className="flex items-center gap-2.5">
            <Smartphone className="h-4 w-4 text-[var(--teal)]" />
            <h3 className="text-base font-semibold text-[var(--text)]">
              Phase 0–7 Android build plan
            </h3>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs border-collapse">
              <thead>
                <tr className="border-b border-[var(--border)] text-[var(--text-muted)]">
                  <th className="py-2 pr-3 font-medium">Phase</th>
                  <th className="py-2 pr-3 font-medium">Build</th>
                  <th className="py-2 font-medium">Done when</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--border)]">
                {PHASES.map((row) => (
                  <tr key={row.p} className="align-top">
                    <td className="py-2.5 pr-3 font-mono tabular-nums text-[var(--violet)]">{row.p}</td>
                    <td className="py-2.5 pr-3">
                      <div className="font-medium text-[var(--text)]">{row.title}</div>
                      <div className="text-[var(--text-muted)] mt-0.5">{row.scope}</div>
                    </td>
                    <td className="py-2.5 text-[var(--text-secondary)]">{row.done}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>

        <div className="lg:col-span-5 flex flex-col gap-5">
          <div className="mn-card p-6 space-y-3 flex-1">
            <div className="flex items-center gap-2">
              <TriangleAlert className="h-4 w-4 text-[var(--gold)]" />
              <h3 className="text-base font-semibold text-[var(--text)]">Key engineering risks</h3>
            </div>
            <ul className="space-y-2.5 text-xs text-[var(--text-secondary)] leading-relaxed list-disc pl-4">
              {RISKS.map((r) => (
                <li key={r}>{r}</li>
              ))}
            </ul>
          </div>

          <div className="mn-card p-6 space-y-2.5">
            <h3 className="text-base font-semibold text-[var(--text)]">To kick off Android Phase 0</h3>
            <p className="text-xs text-[var(--text-secondary)] leading-relaxed">
              This interactive web workspace cannot compile an Android APK or access other apps directly. When you start the Kotlin/Jetpack Compose Phase 0 repo, share:
            </p>
            <ol className="text-xs text-[var(--text)] space-y-1.5 list-decimal pl-4">
              <li>Your exact phone model (SoC / RAM for model benchmarking)</li>
              <li>Your Android version (11–16)</li>
              <li>The OCR scripts &amp; languages you read daily</li>
            </ol>
          </div>
        </div>
      </section>
    </div>
  );
}
