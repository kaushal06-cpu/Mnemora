interface IconProps {
  className?: string;
}

export function TodayIcon({ className = 'w-5 h-5' }: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" className={className} aria-hidden="true">
      <path d="M5 4v16M19 4v16M5 8h14M5 13h14M5 17.5h9" />
    </svg>
  );
}

export function AskIcon({ className = 'w-5 h-5' }: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" className={className} aria-hidden="true">
      <path d="M9 9.2c0-1.8 1.4-3.2 3.1-3.2 1.7 0 2.9 1.1 2.9 2.6 0 1.8-2.9 2.3-2.9 4.2" />
      <path d="M12.1 17.2v.2" strokeWidth="2.2" />
      <path d="M4 5.5c5.2-1 10.8-1 16 0M4 19.5c5.2-.6 10.8-.6 16 0" opacity="0.55" />
    </svg>
  );
}

export function PhotosIcon({ className = 'w-5 h-5' }: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" className={className} aria-hidden="true">
      <rect x="4" y="5" width="16" height="14" strokeDasharray="3 2" />
      <path d="M6.5 16l4-4 3 3 2.5-2.2 2 2.2" />
      <circle cx="9.2" cy="9.2" r="1.3" />
    </svg>
  );
}

export function ThreadsIcon({ className = 'w-5 h-5' }: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" className={className} aria-hidden="true">
      <path d="M4 7c5 0 6 10 11 10 2.5 0 4-1.5 5-3" />
      <path d="M4 17c5 0 6-10 11-10 2.5 0 4 1.5 5 3" strokeDasharray="3 2.5" />
    </svg>
  );
}

export function LooseEndsIcon({ className = 'w-5 h-5' }: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" className={className} aria-hidden="true">
      <path d="M4 8h11c2.5 0 4 2 2.5 4.2-.9 1.3-2.6 1.6-4.5 1.6H8" />
      <path d="M4 16.5h6.5c1.5 0 2.3 1.4 3.5 1.5" strokeDasharray="2.5 2.5" />
    </svg>
  );
}

export function SettingsIcon({ className = 'w-5 h-5' }: IconProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" className={className} aria-hidden="true">
      <path d="M4 7h16M4 12h16M4 17h16" />
      <path d="M9 5v4M15 10v4M10 15v4" strokeWidth="2.2" />
    </svg>
  );
}
