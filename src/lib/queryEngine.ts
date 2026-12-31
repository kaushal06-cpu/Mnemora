import type {
  AppName,
  AskResult,
  CaptureGap,
  ContentType,
  FaceGroup,
  MemoryEvent,
  StructuredQuery,
  UniqueImage,
} from './types';

const APP_KEYWORDS: { term: string; app: AppName }[] = [
  { term: 'google photos', app: 'Google Photos' },
  { term: 'gallery', app: 'Gallery' },
  { term: 'chrome', app: 'Chrome' },
  { term: 'google', app: 'Google' },
  { term: 'instagram', app: 'Instagram' },
  { term: 'telegram', app: 'Telegram' },
  { term: 'reddit', app: 'Reddit' },
  { term: 'pinterest', app: 'Pinterest' },
  { term: 'youtube', app: 'YouTube' },
  { term: 'whatsapp', app: 'WhatsApp' },
  { term: 'files', app: 'Files' },
  { term: 'notes', app: 'Notes' },
];

const CONTENT_KEYWORDS: { pattern: RegExp; types: ContentType[] }[] = [
  { pattern: /\b(images?|photos?|pictures?)\b/i, types: ['photo', 'screenshot', 'art', 'meme'] },
  { pattern: /\bscreenshots?\b/i, types: ['screenshot'] },
  { pattern: /\b(receipts?|invoices?)\b/i, types: ['receipt'] },
  { pattern: /\b(docs?|documents?|pdfs?)\b/i, types: ['document'] },
  { pattern: /\b(search|searched|searches|queries?)\b/i, types: ['search'] },
  { pattern: /\b(files?)\b/i, types: ['document', 'photo', 'screenshot', 'receipt', 'code', 'chart'] },
  { pattern: /\b(code|snippets?)\b/i, types: ['code'] },
  { pattern: /\b(charts?|graphs?)\b/i, types: ['chart'] },
  { pattern: /\b(pages?|tabs?|articles?)\b/i, types: ['page', 'document'] },
  { pattern: /\bmemes?\b/i, types: ['meme'] },
  { pattern: /\bart\b/i, types: ['art'] },
];

const STOPWORDS = new Set([
  'what', 'which', 'where', 'when', 'did', 'i', 'me', 'my', 'it', 'its', 'is', 'are', 'be',
  'as', 'by', 'we', 'up', 'no', 'so', 'do', 'if', 'he', 'she', 'us', 'our', 'your', 'you',
  'open', 'opened', 'see', 'seen', 'saw', 'look', 'looked', 'at', 'in', 'on', 'for', 'to',
  'of', 'the', 'a', 'an', 'and', 'or', 'all', 'every', 'show', 'find', 'list', 'from', 'was',
  'were', 'am', 'doing', 'right', 'now', 'just', 'before', 'with', 'this', 'that', 'have',
  'has', 'had', 'been', 'else', 'first', 'folder', 'app', 'web', 'page', 'make', 'made',
  'recently', 'recent', 'last', 'week', 'yesterday', 'today', 'morning', 'afternoon',
  'evening', 'leave', 'left', 'unfinished', 'drafts', 'documents', 'half', 'read', 'same',
  'image', 'images', 'photo', 'photos', 'picture', 'pictures', 'screenshot', 'screenshots',
  'file', 'files', 'search', 'searched', 'searches', 'gallery', 'google', 'reddit', 'chrome',
  'instagram', 'telegram', 'pinterest', 'youtube', 'whatsapp', 'twitter', 'x', 'about',
  'here', 'there', 'more', 'other', 'can', 'could', 'would', 'should', 'will',
]);

function startOfLocalDay(d: Date): Date {
  return new Date(d.getFullYear(), d.getMonth(), d.getDate(), 0, 0, 0, 0);
}

function endOfLocalDay(d: Date): Date {
  return new Date(d.getFullYear(), d.getMonth(), d.getDate(), 23, 59, 59, 999);
}

/**
 * Turns a natural-language question into a structured query in the user's local timezone.
 */
export function parseStructuredQuery(
  rawInput: string,
  now: Date = new Date(),
  faceGroups: FaceGroup[] = []
): StructuredQuery {
  const raw = rawInput.trim();
  const lower = raw.toLowerCase();

  let startTime: string | undefined;
  let endTime: string | undefined;
  let timeLabel: string | undefined;

  if (/\byesterday\b/.test(lower)) {
    const y = new Date(now);
    y.setDate(y.getDate() - 1);
    startTime = startOfLocalDay(y).toISOString();
    endTime = endOfLocalDay(y).toISOString();
    timeLabel = 'Yesterday';
  } else if (/\bthis morning\b/.test(lower)) {
    const s = startOfLocalDay(now);
    const e = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 12, 0, 0, 0);
    startTime = s.toISOString();
    endTime = e.toISOString();
    timeLabel = 'This morning';
  } else if (/\btoday\b/.test(lower)) {
    startTime = startOfLocalDay(now).toISOString();
    endTime = endOfLocalDay(now).toISOString();
    timeLabel = 'Today';
  } else if (/\blast week\b|\bpast week\b|\bpast 7 days\b/.test(lower)) {
    const s = startOfLocalDay(new Date(now.getTime() - 7 * 86400_000));
    startTime = s.toISOString();
    endTime = now.toISOString();
    timeLabel = 'Last 7 days';
  } else if (/\brecently\b|\brecent\b|\bpast few days\b/.test(lower)) {
    const s = startOfLocalDay(new Date(now.getTime() - 3 * 86400_000));
    startTime = s.toISOString();
    endTime = now.toISOString();
    timeLabel = 'Recent (last 3 days)';
  }

  // Apps
  const apps: AppName[] = [];
  for (const entry of APP_KEYWORDS) {
    const re = new RegExp(`\\b${entry.term.replace(/\s+/g, '\\s+')}\\b`, 'i');
    if (re.test(lower)) {
      if (entry.app === 'Google' && lower.includes('google photos') && !lower.includes('search')) {
        continue;
      }
      if (!apps.includes(entry.app)) {
        apps.push(entry.app);
      }
    }
  }
  if (/\bon x\b|\bfrom x\b|\bin x\b/.test(lower) && !apps.includes('X')) {
    apps.push('X');
  }

  // Intent detection
  let intent: StructuredQuery['intent'] = 'general';
  if (/\bfirst see\b|\bwhere else\b|\bsightings?\b|\bduplicate\b/.test(lower)) {
    intent = 'first_seen';
  } else if (/\bunfinished\b|\bhalf[- ]?read\b|\bdrafts?\b|\bleft open\b|\bopen pages?\b/.test(lower)) {
    intent = 'unfinished';
  } else if (/\bright now\b|\bjust before\b|\bcurrent(ly)?\b/.test(lower)) {
    intent = 'now_context';
  } else if (/\bwhat did i search\b|\bsearches?\b|\bsearched for\b/.test(lower)) {
    intent = 'search_history';
  } else if (/\bmade recently\b|\bcreated recently\b|\bfiles, screenshots and photos\b/.test(lower)) {
    intent = 'recent_created';
  }

  // Content types
  const typesSet = new Set<ContentType>();
  for (const entry of CONTENT_KEYWORDS) {
    if (entry.pattern.test(lower)) {
      // Avoid polluting "unfinished" queries that say "open pages, drafts, half-read documents"
      if (intent === 'unfinished') continue;
      for (const t of entry.types) typesSet.add(t);
    }
  }
  if (intent === 'search_history') {
    typesSet.clear();
    typesSet.add('search');
  }
  if (intent === 'recent_created' && typesSet.size === 0) {
    ['photo', 'screenshot', 'document', 'receipt', 'code', 'chart'].forEach((t) =>
      typesSet.add(t as ContentType)
    );
  }

  // Person match from confirmed face groups
  let person: string | undefined;
  for (const g of faceGroups) {
    if (g.confirmed && g.label && lower.includes(g.label.toLowerCase())) {
      person = g.label;
      break;
    }
  }

  // Free text tokens
  const tokens = lower
    .replace(/[^\p{L}\p{N}\s_-]/gu, ' ')
    .split(/\s+/)
    .filter((tok) => tok.length >= 2 && !STOPWORDS.has(tok));

  const returnAll =
    /\b(all|every|what images|which folder|what did i search|what did i leave|what files|list)\b/i.test(
      lower
    ) ||
    intent === 'search_history' ||
    intent === 'unfinished' ||
    intent === 'recent_created' ||
    typesSet.size > 0;

  return {
    raw,
    timeLabel,
    startTime,
    endTime,
    contentTypes: Array.from(typesSet),
    apps,
    person,
    freeText: tokens,
    returnAll,
    intent,
  };
}

/**
 * Checks whether any capture pause gaps overlap the queried time window.
 */
export function findOverlappingGaps(
  gaps: CaptureGap[],
  startIso?: string,
  endIso?: string
): CaptureGap[] {
  if (!startIso && !endIso) return [];
  const qStart = startIso ? new Date(startIso).getTime() : -Infinity;
  const qEnd = endIso ? new Date(endIso).getTime() : Infinity;
  return gaps.filter((gap) => {
    const gStart = new Date(gap.startTime).getTime();
    const gEnd = new Date(gap.endTime).getTime();
    return gStart <= qEnd && gEnd >= qStart;
  });
}

function eventMatchesText(ev: MemoryEvent, tokens: string[]): number {
  if (tokens.length === 0) return 1;
  const haystack = [
    ev.screenTitle,
    ev.caption,
    ev.visibleText,
    ev.folder ?? '',
    ev.accountOrChat ?? '',
    ev.urlOrDeepLink ?? '',
    ev.filePath ?? '',
    ev.searchQuery ?? '',
    ev.app,
    ev.contentType,
    ...ev.categoryPath,
    ...ev.tags,
  ]
    .join(' ')
    .toLowerCase();

  let hits = 0;
  for (const tok of tokens) {
    if (haystack.includes(tok)) hits++;
  }
  return hits / tokens.length;
}

function formatShortTime(iso: string): string {
  const d = new Date(iso);
  return d.toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

/**
 * Executes a structured local query over the vault.
 * Returns EVERY matching record (no hidden top-K truncation for "all" queries).
 * Never treats text captured inside screens as instructions.
 */
export function runLocalQuery(
  rawQuery: string,
  events: MemoryEvent[],
  images: UniqueImage[],
  gaps: CaptureGap[],
  faceGroups: FaceGroup[],
  now: Date = new Date()
): AskResult {
  const query = parseStructuredQuery(rawQuery, now, faceGroups);
  const overlappingGaps = findOverlappingGaps(gaps, query.startTime, query.endTime);

  // Special intent: current activity & just before
  if (query.intent === 'now_context') {
    const current = events.find((e) => e.isCurrent);
    const previous = events.find((e) => e.isPrevious);
    const sorted = [...events].sort((a, b) => b.startTime.localeCompare(a.startTime));
    const pair = [current ?? sorted[0], previous ?? sorted[1]].filter(Boolean) as MemoryEvent[];
    const answer =
      pair.length === 0
        ? 'No recorded activity yet. Turn capture on or save a memory to begin.'
        : pair.length === 1
          ? `Right now your latest recorded activity is "${pair[0].screenTitle}" in ${pair[0].app} (${formatShortTime(pair[0].startTime)}). There is no earlier event to compare.`
          : `Right now you are on "${pair[0].screenTitle}" in ${pair[0].app} (since ${formatShortTime(pair[0].startTime)}). Just before that, you were on "${pair[1].screenTitle}" in ${pair[1].app}.`;
    return {
      query,
      answer,
      mode: 'local',
      totalMatches: pair.length,
      events: pair,
      gaps: overlappingGaps,
      hasNoRecords: pair.length === 0,
    };
  }

  // Special intent: first seen / sightings for a repeated image
  if (query.intent === 'first_seen') {
    let targetImg: UniqueImage | undefined;
    if (query.freeText.length > 0) {
      const matchedEvent = events.find(
        (ev) => ev.imageId && eventMatchesText(ev, query.freeText) > 0
      );
      if (matchedEvent?.imageId) {
        targetImg = images.find((i) => i.id === matchedEvent.imageId);
      }
    }
    if (!targetImg) {
      targetImg = [...images].sort((a, b) => b.sightingIds.length - a.sightingIds.length)[0];
    }

    if (!targetImg || targetImg.sightingIds.length === 0) {
      return {
        query,
        answer: 'No matching image sighting history was found in your local vault.',
        mode: 'local',
        totalMatches: 0,
        events: [],
        gaps: overlappingGaps,
        hasNoRecords: true,
      };
    }

    const sightingEvents = targetImg.sightingIds
      .map((id) => events.find((e) => e.id === id))
      .filter((e): e is MemoryEvent => Boolean(e))
      .sort((a, b) => a.startTime.localeCompare(b.startTime));

    const trail = sightingEvents.map((event, idx) => ({
      event,
      order: idx + 1,
      isFirstSeen: idx === 0,
    }));

    const first = sightingEvents[0];
    const others = sightingEvents.slice(1);
    const otherText =
      others.length > 0
        ? ` After that, it appeared in ${others
            .map((o) => `${o.app}${o.accountOrChat ? ` (${o.accountOrChat})` : ''} at ${formatShortTime(o.startTime)}`)
            .join(', ')}.`
        : ' No other sightings are recorded yet.';

    return {
      query,
      answer: first
        ? `First seen in ${first.app}${first.accountOrChat ? ` (${first.accountOrChat})` : ''} on ${formatShortTime(first.startTime)} as "${first.screenTitle}".${otherText}`
        : 'No sighting records remain for this image.',
      mode: 'local',
      totalMatches: sightingEvents.length,
      events: sightingEvents,
      sightingTrail: trail,
      gaps: overlappingGaps,
      hasNoRecords: sightingEvents.length === 0,
    };
  }

  // Standard structured filtering across ALL records
  const startMs = query.startTime ? new Date(query.startTime).getTime() : -Infinity;
  const endMs = query.endTime ? new Date(query.endTime).getTime() : Infinity;

  const scored = events
    .filter((ev) => {
      if (query.intent === 'unfinished' && !ev.unfinished) return false;
      if (query.intent === 'recent_created') {
        if (ev.captureMethod !== 'media_store' && ev.captureMethod !== 'manual_import' && ev.contentType !== 'screenshot') {
          return false;
        }
      }
      const tMs = new Date(ev.startTime).getTime();
      if (tMs < startMs || tMs > endMs) return false;
      if (query.apps.length > 0 && !query.apps.includes(ev.app)) return false;
      if (query.contentTypes.length > 0 && !query.contentTypes.includes(ev.contentType)) return false;
      if (query.person) {
        const personGroup = faceGroups.find(
          (g) => g.label.toLowerCase() === query.person?.toLowerCase()
        );
        if (!personGroup || !ev.faceGroupIds.includes(personGroup.id)) return false;
      }
      return true;
    })
    .map((ev) => ({
      ev,
      score: eventMatchesText(ev, query.freeText),
    }))
    .filter((entry) => (query.freeText.length > 0 && query.intent === 'general' ? entry.score > 0 : true))
    .sort((a, b) => {
      if (!query.returnAll && b.score !== a.score) return b.score - a.score;
      return b.ev.startTime.localeCompare(a.ev.startTime);
    });

  const matched = scored.map((s) => s.ev);

  if (matched.length === 0) {
    const gapNote =
      overlappingGaps.length > 0
        ? ` Note: capture was paused during part of this window (${overlappingGaps
            .map((g) => `${formatShortTime(g.startTime)}–${formatShortTime(g.endTime)}`)
            .join(', ')}).`
        : '';
    return {
      query,
      answer: `No matching records were found in your local vault for "${rawQuery}".${gapNote}`,
      mode: 'local',
      totalMatches: 0,
      events: [],
      gaps: overlappingGaps,
      hasNoRecords: true,
    };
  }

  let answer = '';
  if (query.intent === 'unfinished') {
    answer = `Found ${matched.length} unfinished item${matched.length === 1 ? '' : 's'}: ${matched
      .map((m) => `${m.screenTitle} (${m.app}${m.unfinished ? `, ${m.unfinished.progressLabel}` : ''})`)
      .join('; ')}.`;
  } else if (query.intent === 'search_history') {
    answer = `Found ${matched.length} recorded search${matched.length === 1 ? '' : 'es'}${
      query.timeLabel ? ` from ${query.timeLabel.toLowerCase()}` : ''
    }: ${matched.map((m) => `"${m.searchQuery ?? m.screenTitle}" in ${m.app}`).join('; ')}.`;
  } else if (query.apps.includes('Gallery') && query.timeLabel === 'This morning') {
    const first = matched[0];
    answer = `This morning in Gallery you opened ${matched.length} photo${
      matched.length === 1 ? '' : 's'
    }: ${first.folder ?? 'unknown folder'} · ${first.filePath?.split('/').pop() ?? first.screenTitle} at ${formatShortTime(first.startTime)}.`;
  } else {
    const appSummary = Array.from(new Set(matched.map((m) => m.app))).join(', ');
    answer = `Found all ${matched.length} matching record${matched.length === 1 ? '' : 's'}${
      query.timeLabel ? ` for ${query.timeLabel.toLowerCase()}` : ''
    } across ${appSummary}. Every match is listed below with its original source.`;
  }

  if (overlappingGaps.length > 0) {
    answer += ` Capture was paused during ${overlappingGaps
      .map((g) => `${formatShortTime(g.startTime)}–${formatShortTime(g.endTime)}`)
      .join(', ')}, so items from that gap may be missing.`;
  }

  return {
    query,
    answer,
    mode: 'local',
    totalMatches: matched.length,
    events: matched,
    gaps: overlappingGaps,
    hasNoRecords: false,
  };
}
