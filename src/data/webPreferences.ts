import { WandPointerMode } from '../model/gestureModels';

export const STORAGE_KEY_ACCESSIBILITY = 'gestocam_accessibility_enabled';
export const STORAGE_KEY_WAND_MODE = 'gestocam_wand_mode';

export interface StorageLike {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem?(key: string): void;
}

function resolveDefaultStorage(storage?: StorageLike | null): StorageLike | null {
  if (storage !== undefined) {
    return storage;
  }
  try {
    return typeof localStorage !== 'undefined' ? localStorage : null;
  } catch {
    return null;
  }
}

export function isValidWandPointerMode(raw: unknown): raw is WandPointerMode {
  return (
    raw === WandPointerMode.AUTO_WAND ||
    raw === WandPointerMode.ALWAYS_ON ||
    raw === WandPointerMode.OFF
  );
}

export function readStoredWandMode(storage?: StorageLike | null): WandPointerMode {
  const store = resolveDefaultStorage(storage);
  if (!store) return WandPointerMode.AUTO_WAND;
  try {
    const raw = store.getItem(STORAGE_KEY_WAND_MODE);
    return isValidWandPointerMode(raw) ? raw : WandPointerMode.AUTO_WAND;
  } catch {
    return WandPointerMode.AUTO_WAND;
  }
}

export function writeStoredWandMode(
  mode: WandPointerMode,
  storage?: StorageLike | null,
): boolean {
  const store = resolveDefaultStorage(storage);
  if (!store) return false;
  try {
    store.setItem(STORAGE_KEY_WAND_MODE, mode);
    return true;
  } catch {
    return false;
  }
}

export function readStoredAccessibilityEnabled(storage?: StorageLike | null): boolean {
  const store = resolveDefaultStorage(storage);
  if (!store) return false;
  try {
    return store.getItem(STORAGE_KEY_ACCESSIBILITY) === 'true';
  } catch {
    return false;
  }
}

export function writeStoredAccessibilityEnabled(
  enabled: boolean,
  storage?: StorageLike | null,
): boolean {
  const store = resolveDefaultStorage(storage);
  if (!store) return false;
  try {
    store.setItem(STORAGE_KEY_ACCESSIBILITY, enabled ? 'true' : 'false');
    return true;
  } catch {
    return false;
  }
}

export function resetWebPreferences(storage?: StorageLike | null): void {
  const store = resolveDefaultStorage(storage);
  if (!store) return;
  try {
    store.removeItem?.(STORAGE_KEY_WAND_MODE);
    store.removeItem?.(STORAGE_KEY_ACCESSIBILITY);
  } catch {
    // Ignore storage removal errors
  }
}
