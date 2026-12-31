import { DEFAULT_EXCLUSIONS } from './storage';
import type { VaultState } from './types';

const DB_NAME = 'mnemora_loom_db';
const DB_VERSION = 1;
const STORE_STATE = 'vault';
const STORE_BLOBS = 'image_blobs';
const STATE_KEY = 'primary';

export interface SaveOutcome {
  ok: boolean;
  error?: string;
}

export function createEmptyVault(): VaultState {
  return {
    events: [],
    images: [],
    faceGroups: [],
    proposedCategories: [],
    correctionRules: [],
    captureGaps: [],
    exclusions: DEFAULT_EXCLUSIONS,
    askHistory: [],
    askDraft: '',
    retentionDays: 90,
    logoStudy: 'finger_knot',
  };
}

function openDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === 'undefined') {
      reject(new Error('IndexedDB is not available in this browser context.'));
      return;
    }
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(STORE_STATE)) {
        db.createObjectStore(STORE_STATE);
      }
      if (!db.objectStoreNames.contains(STORE_BLOBS)) {
        db.createObjectStore(STORE_BLOBS);
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error('Failed to open IndexedDB.'));
  });
}

export async function loadVaultFromDb(): Promise<{ state: VaultState; error?: string }> {
  try {
    const db = await openDb();
    const state = await new Promise<VaultState | undefined>((resolve, reject) => {
      const tx = db.transaction(STORE_STATE, 'readonly');
      const req = tx.objectStore(STORE_STATE).get(STATE_KEY);
      req.onsuccess = () => resolve(req.result as VaultState | undefined);
      req.onerror = () => reject(req.error ?? new Error('Read failed.'));
    });
    db.close();
    if (!state || !Array.isArray(state.events)) {
      return { state: createEmptyVault() };
    }
    return {
      state: {
        ...createEmptyVault(),
        ...state,
      },
    };
  } catch (err) {
    return {
      state: createEmptyVault(),
      error: err instanceof Error ? err.message : 'Could not load stored data.',
    };
  }
}

export async function saveVaultToDb(state: VaultState): Promise<SaveOutcome> {
  try {
    const db = await openDb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(STORE_STATE, 'readwrite');
      tx.objectStore(STORE_STATE).put(state, STATE_KEY);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error ?? new Error('Database write failed.'));
      tx.onabort = () => reject(tx.error ?? new Error('Database transaction aborted.'));
    });
    db.close();
    return { ok: true };
  } catch (err) {
    return {
      ok: false,
      error: err instanceof Error ? err.message : 'Storage write failed — your change may not be saved.',
    };
  }
}

export async function putImageBlob(imageId: string, blob: Blob): Promise<SaveOutcome> {
  try {
    const db = await openDb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(STORE_BLOBS, 'readwrite');
      tx.objectStore(STORE_BLOBS).put(blob, imageId);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error ?? new Error('Failed to store image file.'));
    });
    db.close();
    return { ok: true };
  } catch (err) {
    return {
      ok: false,
      error: err instanceof Error ? err.message : 'Failed to store image file in IndexedDB.',
    };
  }
}

export async function getImageBlob(imageId: string): Promise<Blob | null> {
  try {
    const db = await openDb();
    const blob = await new Promise<Blob | undefined>((resolve, reject) => {
      const tx = db.transaction(STORE_BLOBS, 'readonly');
      const req = tx.objectStore(STORE_BLOBS).get(imageId);
      req.onsuccess = () => resolve(req.result as Blob | undefined);
      req.onerror = () => reject(req.error ?? new Error('Image read failed.'));
    });
    db.close();
    return blob ?? null;
  } catch {
    return null;
  }
}

export async function deleteImageBlob(imageId: string): Promise<void> {
  try {
    const db = await openDb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(STORE_BLOBS, 'readwrite');
      tx.objectStore(STORE_BLOBS).delete(imageId);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error ?? new Error('Image delete failed.'));
    });
    db.close();
  } catch {
    // caller handles state deletion
  }
}

export async function clearEntireDb(): Promise<SaveOutcome> {
  try {
    const db = await openDb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction([STORE_STATE, STORE_BLOBS], 'readwrite');
      tx.objectStore(STORE_STATE).clear();
      tx.objectStore(STORE_BLOBS).clear();
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error ?? new Error('Failed to erase vault.'));
    });
    db.close();
    return { ok: true };
  } catch (err) {
    return {
      ok: false,
      error: err instanceof Error ? err.message : 'Failed to erase IndexedDB.',
    };
  }
}
