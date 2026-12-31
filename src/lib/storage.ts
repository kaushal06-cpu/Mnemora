import type { AppName, ExclusionRule, VaultState } from './types';

export const VAULT_STORAGE_KEY = 'mnemora_vault_v1';

export const DEFAULT_EXCLUSIONS: ExclusionRule[] = [
  { id: 'ex-bank', kind: 'app', pattern: 'Banking & payment apps', category: 'banking', lockedDefault: true, enabled: true },
  { id: 'ex-pw', kind: 'app', pattern: 'Password managers', category: 'password_manager', lockedDefault: true, enabled: true },
  { id: 'ex-auth', kind: 'app', pattern: 'Authenticator apps', category: 'authenticator', lockedDefault: true, enabled: true },
  { id: 'ex-incog', kind: 'site', pattern: 'Incognito & private tabs', category: 'incognito', lockedDefault: true, enabled: true },
  { id: 'ex-fields', kind: 'site', pattern: 'Password & card input fields', category: 'password_manager', lockedDefault: true, enabled: true },
];

export interface DeleteImpact {
  eventsRemoved: number;
  imagesRemoved: number;
  faceRefsUpdated: number;
}

/**
 * Deletes specific event IDs and cascades removal through derived unique images,
 * face cluster references, and proposed categories (leaving nothing behind).
 */
export function cascadeDeleteEvents(
  state: VaultState,
  eventIdsToDelete: Set<string>
): { next: VaultState; impact: DeleteImpact } {
  if (eventIdsToDelete.size === 0) {
    return {
      next: state,
      impact: { eventsRemoved: 0, imagesRemoved: 0, faceRefsUpdated: 0 },
    };
  }

  const events = state.events.filter((e) => !eventIdsToDelete.has(e.id));
  const removedEventsCount = state.events.length - events.length;

  let imagesRemoved = 0;
  const images = state.images
    .map((img) => ({
      ...img,
      sightingIds: img.sightingIds.filter((id) => !eventIdsToDelete.has(id)),
    }))
    .filter((img) => {
      if (img.sightingIds.length === 0) {
        imagesRemoved++;
        return false;
      }
      return true;
    });

  let faceRefsUpdated = 0;
  const faceGroups = state.faceGroups
    .map((fg) => {
      const nextIds = fg.eventIds.filter((id) => !eventIdsToDelete.has(id));
      if (nextIds.length !== fg.eventIds.length) faceRefsUpdated++;
      return { ...fg, eventIds: nextIds };
    })
    .filter((fg) => fg.eventIds.length > 0);

  const proposedCategories = state.proposedCategories
    .map((pc) => {
      const nextIds = pc.eventIds.filter((id) => !eventIdsToDelete.has(id));
      return { ...pc, eventIds: nextIds, clusterSize: nextIds.length };
    })
    .filter((pc) => pc.eventIds.length > 0);

  return {
    next: {
      ...state,
      events,
      images,
      faceGroups,
      proposedCategories,
    },
    impact: {
      eventsRemoved: removedEventsCount,
      imagesRemoved,
      faceRefsUpdated,
    },
  };
}

export function deleteByApp(state: VaultState, app: AppName) {
  const ids = new Set(state.events.filter((e) => e.app === app).map((e) => e.id));
  return cascadeDeleteEvents(state, ids);
}

export function deleteBySite(state: VaultState, hostSubstring: string) {
  const needle = hostSubstring.trim().toLowerCase();
  if (!needle) return cascadeDeleteEvents(state, new Set());
  const ids = new Set(
    state.events
      .filter((e) => (e.urlOrDeepLink ?? '').toLowerCase().includes(needle))
      .map((e) => e.id)
  );
  return cascadeDeleteEvents(state, ids);
}

export function deleteByTimeRange(state: VaultState, startIso: string, endIso: string) {
  const start = new Date(startIso).getTime();
  const end = new Date(endIso).getTime();
  const ids = new Set(
    state.events
      .filter((e) => {
        const t = new Date(e.startTime).getTime();
        return t >= start && t <= end;
      })
      .map((e) => e.id)
  );
  return cascadeDeleteEvents(state, ids);
}

export function estimateVaultSizeKb(state: VaultState): number {
  try {
    const jsonBytes = new TextEncoder().encode(JSON.stringify(state)).length;
    const imageBytes = state.images.reduce((sum, img) => sum + (img.sizeBytes || 0), 0);
    return Math.round((jsonBytes + imageBytes * 0.08) / 1024);
  } catch {
    return 0;
  }
}

export function loadVault(): VaultState | null {
  try {
    const raw = localStorage.getItem(VAULT_STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as VaultState;
    if (!parsed || !Array.isArray(parsed.events)) return null;
    return parsed;
  } catch {
    return null;
  }
}

export function saveVault(state: VaultState): void {
  try {
    localStorage.setItem(VAULT_STORAGE_KEY, JSON.stringify(state));
  } catch {
    // Storage quota exceeded — caller shows storage indicator in Privacy Centre
  }
}
