import type { LogoStudy } from '../lib/types';

export interface RemembranceStringProps {
  study?: LogoStudy;
  size?: number;
  color?: string;
  knockoutColor?: string;
  className?: string;
  title?: string;
}

export const REMEMBRANCE_STUDIES: {
  id: LogoStudy;
  name: string;
  note: string;
}[] = [
  {
    id: 'finger_knot',
    name: 'Study 1 · Finger knot',
    note: 'A single uneven thread forming a soft lowercase m with one clear cross-tie and a short trailing end.',
  },
  {
    id: 'double_loop',
    name: 'Study 2 · Double loop',
    note: 'Two tightly drawn loops echoing a ribbon tied twice round a finger, heavier at 48 px.',
  },
  {
    id: 'loose_tie',
    name: 'Study 3 · Loose tie',
    note: 'Open, calligraphic m-knot pulled gently left-to-right with a longer hanging tail.',
  },
];

/**
 * The Remembrance String mark.
 * Strictly solid thread colour (default madder #A3342B), clear over/under crossings via knockout gap.
 * No gradients, sparks, brains, robots, or dots joined by lines.
 */
export function RemembranceStringLogo({
  study = 'finger_knot',
  size = 44,
  color = 'var(--madder)',
  knockoutColor = 'var(--cloth-bg)',
  className = '',
  title = 'Mnemora Remembrance String mark',
}: RemembranceStringProps) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 64 64"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      className={`shrink-0 ${className}`}
      role="img"
      aria-label={title}
    >
      {study === 'finger_knot' && (
        <>
          <path
            d="M11 45 C11 30, 15 19, 22 20 C28 21, 29 36, 30 43"
            stroke={color}
            strokeWidth="4.4"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
          {/* Knockout gap for crisp over-and-under crossing */}
          <path
            d="M25 32 C30 28, 37 28, 42 32"
            stroke={knockoutColor}
            strokeWidth="8.2"
            strokeLinecap="round"
          />
          <path
            d="M30 43 C31 31, 36 18, 43 19 C50 20, 51 32, 49 41 C48 48, 54 51, 58 46"
            stroke={color}
            strokeWidth="4.4"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
          <path
            d="M12 38 C20 28, 44 26, 52 35"
            stroke={color}
            strokeWidth="3.8"
            strokeLinecap="round"
          />
        </>
      )}

      {study === 'double_loop' && (
        <>
          <path
            d="M12 46 C10 27, 17 16, 25 21 C31 25, 29 44, 21 44 C15 44, 15 32, 23 28"
            stroke={color}
            strokeWidth="4.2"
            strokeLinecap="round"
          />
          <path
            d="M27 32 C33 26, 40 26, 45 31"
            stroke={knockoutColor}
            strokeWidth="8"
            strokeLinecap="round"
          />
          <path
            d="M23 28 C31 24, 37 16, 44 21 C50 25, 49 44, 41 44 C35 44, 36 30, 46 31 C52 32, 56 38, 54 47"
            stroke={color}
            strokeWidth="4.2"
            strokeLinecap="round"
          />
        </>
      )}

      {study === 'loose_tie' && (
        <>
          <path
            d="M9 43 C11 26, 17 18, 23 22 C27 25, 28 38, 29 42"
            stroke={color}
            strokeWidth="4.1"
            strokeLinecap="round"
          />
          <path
            d="M21 34 C29 29, 39 29, 46 34"
            stroke={knockoutColor}
            strokeWidth="7.8"
            strokeLinecap="round"
          />
          <path
            d="M29 42 C31 28, 37 19, 43 22 C49 25, 48 39, 46 43 C44 48, 38 51, 31 50 C25 49, 21 53, 17 55"
            stroke={color}
            strokeWidth="4.1"
            strokeLinecap="round"
          />
          <path
            d="M12 36 C21 29, 42 29, 52 36"
            stroke={color}
            strokeWidth="3.6"
            strokeLinecap="round"
          />
        </>
      )}
    </svg>
  );
}

export function buildRemembranceSvgMarkup(study: LogoStudy): string {
  const bodies: Record<LogoStudy, string> = {
    finger_knot: `
      <path d="M11 45 C11 30, 15 19, 22 20 C28 21, 29 36, 30 43" stroke="#A3342B" stroke-width="4.4" stroke-linecap="round" stroke-linejoin="round"/>
      <path d="M30 43 C31 31, 36 18, 43 19 C50 20, 51 32, 49 41 C48 48, 54 51, 58 46" stroke="#A3342B" stroke-width="4.4" stroke-linecap="round" stroke-linejoin="round"/>
      <path d="M12 38 C20 28, 44 26, 52 35" stroke="#A3342B" stroke-width="3.8" stroke-linecap="round"/>
    `,
    double_loop: `
      <path d="M12 46 C10 27, 17 16, 25 21 C31 25, 29 44, 21 44 C15 44, 15 32, 23 28" stroke="#A3342B" stroke-width="4.2" stroke-linecap="round"/>
      <path d="M23 28 C31 24, 37 16, 44 21 C50 25, 49 44, 41 44 C35 44, 36 30, 46 31 C52 32, 56 38, 54 47" stroke="#A3342B" stroke-width="4.2" stroke-linecap="round"/>
    `,
    loose_tie: `
      <path d="M9 43 C11 26, 17 18, 23 22 C27 25, 28 38, 29 42" stroke="#A3342B" stroke-width="4.1" stroke-linecap="round"/>
      <path d="M29 42 C31 28, 37 19, 43 22 C49 25, 48 39, 46 43 C44 48, 38 51, 31 50 C25 49, 21 53, 17 55" stroke="#A3342B" stroke-width="4.1" stroke-linecap="round"/>
      <path d="M12 36 C21 29, 42 29, 52 36" stroke="#A3342B" stroke-width="3.6" stroke-linecap="round"/>
    `,
  };
  return `<svg width="256" height="256" viewBox="0 0 64 64" fill="none" xmlns="http://www.w3.org/2000/svg">\n${bodies[study].trim()}\n</svg>`;
}
