import { useId } from 'react';
import type { LogoVariant } from '../lib/types';

export interface MemoryKnotProps {
  variant?: LogoVariant;
  size?: number;
  monochrome?: boolean;
  monoColor?: string;
  animated?: boolean;
  className?: string;
  title?: string;
}

export const LOGO_CONCEPTS: {
  id: LogoVariant;
  name: string;
  note: string;
}[] = [
  {
    id: 'ribbon',
    name: 'Continuous Ribbon',
    note: 'A single sweeping M-curve looping smoothly through saw, saved, and recalled nodes with a gold spark at recall.',
  },
  {
    id: 'folded',
    name: 'Folded Silk',
    note: 'Sharp architectural ribbon folds creating depth and crisp legibility down to 48 px.',
  },
  {
    id: 'aperture',
    name: 'Knot Loop',
    note: 'An endless soft figure-M knot enclosed in a calm circular balance, ideal for Android adaptive icons.',
  },
];

export function MemoryKnotLogo({
  variant = 'ribbon',
  size = 40,
  monochrome = false,
  monoColor = 'currentColor',
  animated = false,
  className = '',
  title = 'Mnemora Memory Knot logo',
}: MemoryKnotProps) {
  const uid = useId().replace(/:/g, '');
  const gradId = `mn-grad-${uid}`;
  const glowId = `mn-glow-${uid}`;

  const strokeUrl = monochrome ? monoColor : `url(#${gradId})`;
  const nodeColorA = monochrome ? monoColor : '#7C6CFF';
  const nodeColorB = monochrome ? monoColor : '#53A8EC';
  const nodeColorC = monochrome ? monoColor : '#35D6C8';
  const sparkColor = monochrome ? monoColor : '#E8C27A';

  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 64 64"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      className={`shrink-0 ${animated ? 'motion-safe:transition-transform motion-safe:duration-500' : ''} ${className}`}
      role="img"
      aria-label={title}
    >
      <defs>
        <linearGradient id={gradId} x1="8" y1="50" x2="56" y2="14" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#7C6CFF" />
          <stop offset="55%" stopColor="#4F9EEA" />
          <stop offset="100%" stopColor="#35D6C8" />
        </linearGradient>
        <filter id={glowId} x="-35%" y="-35%" width="170%" height="170%">
          <feGaussianBlur stdDeviation="2.1" result="blur" />
          <feMerge>
            <feMergeNode in="blur" />
            <feMergeNode in="SourceGraphic" />
          </feMerge>
        </filter>
      </defs>

      {variant === 'ribbon' && (
        <>
          <path
            d="M11 47 C11 26, 17 16, 22 18 C27 20, 27 42, 32 42 C37 42, 37 20, 42 18 C47 16, 53 26, 53 47"
            stroke={strokeUrl}
            strokeWidth="6.2"
            strokeLinecap="round"
            strokeLinejoin="round"
            className={animated ? 'motion-safe:animate-[pulse_4s_ease-in-out_infinite]' : ''}
          />
          <path
            d="M11 47 C19 47, 25 32, 32 42 C39 32, 45 47, 53 47"
            stroke={strokeUrl}
            strokeWidth="2.6"
            strokeLinecap="round"
            opacity={monochrome ? 0.55 : 0.45}
          />
          <g filter={monochrome ? undefined : `url(#${glowId})`}>
            <circle cx="19.5" cy="21.5" r="3.4" fill={nodeColorA} />
            <circle cx="32" cy="42" r="3.4" fill={nodeColorB} />
            <circle cx="44.5" cy="21.5" r="3.6" fill={nodeColorC} />
          </g>
          <path
            d="M50 11 L51.2 14.3 L54.5 15.5 L51.2 16.7 L50 20 L48.8 16.7 L45.5 15.5 L48.8 14.3 Z"
            fill={sparkColor}
          />
        </>
      )}

      {variant === 'folded' && (
        <>
          <path
            d="M12 48 L12 22 C12 16, 20 14, 24 20 L32 34 L40 20 C44 14, 52 16, 52 22 L52 48"
            stroke={strokeUrl}
            strokeWidth="6.8"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
          <path
            d="M12 48 L24 38 L32 45 L40 38 L52 48"
            stroke={strokeUrl}
            strokeWidth="2.8"
            strokeLinecap="round"
            strokeLinejoin="round"
            opacity={monochrome ? 0.55 : 0.45}
          />
          <g filter={monochrome ? undefined : `url(#${glowId})`}>
            <circle cx="18" cy="18" r="3.2" fill={nodeColorA} />
            <circle cx="32" cy="34" r="3.4" fill={nodeColorB} />
            <circle cx="46" cy="18" r="3.4" fill={nodeColorC} />
          </g>
          <circle cx="51" cy="11.5" r="2.7" fill={sparkColor} />
        </>
      )}

      {variant === 'aperture' && (
        <>
          <circle
            cx="32"
            cy="32"
            r="24"
            stroke={strokeUrl}
            strokeWidth="2.2"
            strokeOpacity={monochrome ? 0.4 : 0.32}
          />
          <path
            d="M16 42 C16 25, 22 19, 27 25 L32 33 L37 25 C42 19, 48 25, 48 42 C48 46, 42 46, 40 41 C38 35, 35 37, 32 41 C29 37, 26 35, 24 41 C22 46, 16 46, 16 42 Z"
            stroke={strokeUrl}
            strokeWidth="4.8"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
          <g filter={monochrome ? undefined : `url(#${glowId})`}>
            <circle cx="22.5" cy="24" r="3.1" fill={nodeColorA} />
            <circle cx="32" cy="40.5" r="3.1" fill={nodeColorB} />
            <circle cx="41.5" cy="24" r="3.3" fill={nodeColorC} />
          </g>
          <path
            d="M47 13 L48 15.6 L50.6 16.6 L48 17.6 L47 20.2 L46 17.6 L43.4 16.6 L46 15.6 Z"
            fill={sparkColor}
          />
        </>
      )}
    </svg>
  );
}

/** Generates standalone downloadable SVG markup for the selected Memory Knot concept. */
export function buildMemoryKnotSvgString(variant: LogoVariant): string {
  const paths: Record<LogoVariant, string> = {
    ribbon: `
      <path d="M11 47 C11 26, 17 16, 22 18 C27 20, 27 42, 32 42 C37 42, 37 20, 42 18 C47 16, 53 26, 53 47" stroke="url(#g)" stroke-width="6.2" stroke-linecap="round" stroke-linejoin="round"/>
      <path d="M11 47 C19 47, 25 32, 32 42 C39 32, 45 47, 53 47" stroke="url(#g)" stroke-width="2.6" stroke-linecap="round" opacity="0.45"/>
      <circle cx="19.5" cy="21.5" r="3.4" fill="#7C6CFF"/>
      <circle cx="32" cy="42" r="3.4" fill="#53A8EC"/>
      <circle cx="44.5" cy="21.5" r="3.6" fill="#35D6C8"/>
      <path d="M50 11 L51.2 14.3 L54.5 15.5 L51.2 16.7 L50 20 L48.8 16.7 L45.5 15.5 L48.8 14.3 Z" fill="#E8C27A"/>
    `,
    folded: `
      <path d="M12 48 L12 22 C12 16, 20 14, 24 20 L32 34 L40 20 C44 14, 52 16, 52 22 L52 48" stroke="url(#g)" stroke-width="6.8" stroke-linecap="round" stroke-linejoin="round"/>
      <path d="M12 48 L24 38 L32 45 L40 38 L52 48" stroke="url(#g)" stroke-width="2.8" stroke-linecap="round" stroke-linejoin="round" opacity="0.45"/>
      <circle cx="18" cy="18" r="3.2" fill="#7C6CFF"/>
      <circle cx="32" cy="34" r="3.4" fill="#53A8EC"/>
      <circle cx="46" cy="18" r="3.4" fill="#35D6C8"/>
      <circle cx="51" cy="11.5" r="2.7" fill="#E8C27A"/>
    `,
    aperture: `
      <circle cx="32" cy="32" r="24" stroke="url(#g)" stroke-width="2.2" stroke-opacity="0.32"/>
      <path d="M16 42 C16 25, 22 19, 27 25 L32 33 L37 25 C42 19, 48 25, 48 42 C48 46, 42 46, 40 41 C38 35, 35 37, 32 41 C29 37, 26 35, 24 41 C22 46, 16 46, 16 42 Z" stroke="url(#g)" stroke-width="4.8" stroke-linecap="round" stroke-linejoin="round"/>
      <circle cx="22.5" cy="24" r="3.1" fill="#7C6CFF"/>
      <circle cx="32" cy="40.5" r="3.1" fill="#53A8EC"/>
      <circle cx="41.5" cy="24" r="3.3" fill="#35D6C8"/>
      <path d="M47 13 L48 15.6 L50.6 16.6 L48 17.6 L47 20.2 L46 17.6 L43.4 16.6 L46 15.6 Z" fill="#E8C27A"/>
    `,
  };
  return `<svg width="256" height="256" viewBox="0 0 64 64" fill="none" xmlns="http://www.w3.org/2000/svg">
  <defs>
    <linearGradient id="g" x1="8" y1="50" x2="56" y2="14" gradientUnits="userSpaceOnUse">
      <stop offset="0%" stop-color="#7C6CFF"/>
      <stop offset="55%" stop-color="#4F9EEA"/>
      <stop offset="100%" stop-color="#35D6C8"/>
    </linearGradient>
  </defs>
  ${paths[variant].trim()}
</svg>`;
}
