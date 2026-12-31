import { useState } from 'react';
import { Code2, FileText, Image as ImageIcon, MessageSquare, Receipt, Search } from 'lucide-react';
import type { MemoryEvent } from '../lib/types';

interface MemoryThumbProps {
  event: Pick<MemoryEvent, 'thumbnail' | 'screenTitle' | 'visualKind' | 'visualMeta' | 'contentType' | 'colors' | 'searchQuery'>;
  className?: string;
  compact?: boolean;
}

export function MemoryThumb({ event, className = 'w-full h-full', compact = false }: MemoryThumbProps) {
  const [imgFailed, setImgFailed] = useState(false);

  if (event.thumbnail && !imgFailed) {
    return (
      <img
        src={event.thumbnail}
        alt={event.screenTitle}
        referrerPolicy="no-referrer"
        onError={() => setImgFailed(true)}
        className={`object-cover ${className}`}
        loading="lazy"
      />
    );
  }

  const kind = event.visualKind ?? (event.contentType === 'search' ? 'search' : event.contentType === 'receipt' ? 'receipt' : event.contentType === 'code' ? 'code' : event.contentType === 'chat' ? 'chat' : 'document');

  if (compact) {
    const iconEl =
      kind === 'search' ? (
        <Search className="h-5 w-5 text-[var(--violet)]" />
      ) : kind === 'receipt' ? (
        <Receipt className="h-5 w-5 text-[var(--gold)]" />
      ) : kind === 'code' ? (
        <Code2 className="h-5 w-5 text-[#35D6C8]" />
      ) : kind === 'chat' ? (
        <MessageSquare className="h-5 w-5 text-[var(--teal)]" />
      ) : (
        <FileText className="h-5 w-5 text-[var(--violet)]" />
      );
    return (
      <div
        className={`flex items-center justify-center ${
          kind === 'code' ? 'bg-[#0F1322]' : 'bg-[var(--bg-subtle)]'
        } ${className}`}
      >
        {iconEl}
      </div>
    );
  }

  if (kind === 'search') {
    return (
      <div className={`flex flex-col justify-between bg-[var(--bg-subtle)] p-3.5 text-[var(--text)] ${className}`}>
        <div className="flex items-center gap-1.5 text-[11px] font-medium text-[var(--text-muted)]">
          <Search className="h-3.5 w-3.5 text-[var(--violet)]" />
          <span>{event.visualMeta?.engine ?? 'Search'}</span>
        </div>
        <p className="line-clamp-2 text-xs font-medium leading-snug text-[var(--text)]">
          “{event.searchQuery ?? event.visualMeta?.query ?? event.screenTitle}”
        </p>
        <div className="flex gap-1.5 opacity-60">
          <span className="h-1.5 w-10 rounded-full bg-[var(--violet)]" />
          <span className="h-1.5 w-6 rounded-full bg-[var(--teal)]" />
        </div>
      </div>
    );
  }

  if (kind === 'receipt') {
    return (
      <div className={`flex flex-col justify-between bg-[var(--bg-subtle)] p-3.5 ${className}`}>
        <div className="flex items-center justify-between text-[11px] text-[var(--gold)]">
          <Receipt className="h-3.5 w-3.5" />
          <span className="font-mono tabular-nums font-medium">{event.visualMeta?.total ?? '$46.33'}</span>
        </div>
        <div className="space-y-1.5">
          <div className="text-xs font-medium text-[var(--text)] truncate">
            {event.visualMeta?.merchant ?? event.screenTitle}
          </div>
          <div className="h-px w-full border-b border-dashed border-[var(--border-strong)]" />
          <div className="flex justify-between text-[11px] text-[var(--text-muted)] font-mono tabular-nums">
            <span>{event.visualMeta?.date ?? 'Receipt'}</span>
            <span>OCR</span>
          </div>
        </div>
      </div>
    );
  }

  if (kind === 'code') {
    return (
      <div className={`flex flex-col justify-between bg-[#0F1322] text-[#C8CCE4] p-3.5 font-mono ${className}`}>
        <div className="flex items-center gap-1.5 text-[10px] text-[#35D6C8]">
          <Code2 className="h-3.5 w-3.5" />
          <span className="truncate">{event.visualMeta?.label ?? 'Passive data'}</span>
        </div>
        <div className="space-y-1 text-[10px] leading-relaxed opacity-85">
          <div className="truncate">&lt;data_only&gt;</div>
          <div className="truncate text-[#8E92AE]">passive text only</div>
          <div className="truncate">&lt;/data_only&gt;</div>
        </div>
      </div>
    );
  }

  if (kind === 'chat') {
    return (
      <div className={`flex flex-col justify-between bg-[var(--bg-subtle)] p-3.5 ${className}`}>
        <div className="flex items-center gap-1.5 text-[11px] text-[var(--teal)]">
          <MessageSquare className="h-3.5 w-3.5" />
          <span className="truncate">{event.visualMeta?.chat ?? 'Chat'}</span>
        </div>
        <div className="space-y-1.5">
          <div className="h-2.5 w-4/5 rounded-md bg-[var(--border-strong)]" />
          <div className="h-2.5 w-3/5 rounded-md bg-[var(--teal-soft)] border border-[var(--teal)]/30" />
          <div className="text-[11px] text-[var(--text-muted)]">{event.visualMeta?.status ?? 'Draft'}</div>
        </div>
      </div>
    );
  }

  if (kind === 'document') {
    return (
      <div className={`flex flex-col justify-between bg-[var(--bg-subtle)] p-3.5 ${className}`}>
        <div className="flex items-center justify-between text-[11px] text-[var(--violet)]">
          <FileText className="h-3.5 w-3.5" />
          <span className="font-mono">{event.visualMeta?.badge ?? 'DOC'}</span>
        </div>
        <div className="space-y-1.5">
          <div className="h-2 w-full rounded bg-[var(--border-strong)]" />
          <div className="h-2 w-4/5 rounded bg-[var(--border-strong)]" />
          <div className="h-2 w-2/3 rounded bg-[var(--border)]" />
          <div className="pt-1 text-[11px] text-[var(--text-muted)] font-mono tabular-nums">
            {event.visualMeta?.progress ?? 'Document'}
          </div>
        </div>
      </div>
    );
  }

  return (
    <div
      className={`flex items-center justify-center bg-[var(--bg-subtle)] text-[var(--text-muted)] ${className}`}
      style={{
        backgroundImage: `linear-gradient(135deg, ${event.colors?.[0] ?? '#7C6CFF'}28, ${event.colors?.[1] ?? '#35D6C8'}22)`,
      }}
    >
      <ImageIcon className="h-5 w-5 opacity-70" />
    </div>
  );
}
