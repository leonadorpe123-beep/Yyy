import test from 'node:test';
import assert from 'node:assert/strict';
import { WandPointerMode } from '../model/gestureModels';
import {
  readStoredAccessibilityEnabled,
  readStoredWandMode,
  resetWebPreferences,
  STORAGE_KEY_ACCESSIBILITY,
  STORAGE_KEY_WAND_MODE,
  type StorageLike,
  writeStoredAccessibilityEnabled,
  writeStoredWandMode,
} from './webPreferences';
import { evaluateVideoFrameProcessing } from '../vision/videoFrameGuard';

function createMemoryStorage(initial: Record<string, string> = {}): StorageLike & {
  dump(): Record<string, string>;
} {
  const map = new Map<string, string>(Object.entries(initial));
  return {
    getItem: (key) => map.get(key) ?? null,
    setItem: (key, value) => {
      map.set(key, value);
    },
    removeItem: (key) => {
      map.delete(key);
    },
    dump: () => Object.fromEntries(map.entries()),
  };
}

test('webPreferences round-trips WandPointerMode and accessibility safely and rejects corrupt values', () => {
  const store = createMemoryStorage({
    [STORAGE_KEY_WAND_MODE]: 'INVALID_MODE',
    [STORAGE_KEY_ACCESSIBILITY]: 'yes',
  });

  assert.equal(readStoredWandMode(store), WandPointerMode.AUTO_WAND);
  assert.equal(readStoredAccessibilityEnabled(store), false);

  assert.equal(writeStoredWandMode(WandPointerMode.ALWAYS_ON, store), true);
  assert.equal(readStoredWandMode(store), WandPointerMode.ALWAYS_ON);

  assert.equal(writeStoredWandMode(WandPointerMode.OFF, store), true);
  assert.equal(readStoredWandMode(store), WandPointerMode.OFF);

  assert.equal(writeStoredAccessibilityEnabled(true, store), true);
  assert.equal(readStoredAccessibilityEnabled(store), true);

  resetWebPreferences(store);
  assert.deepEqual(store.dump(), {});
  assert.equal(readStoredWandMode(store), WandPointerMode.AUTO_WAND);
  assert.equal(readStoredAccessibilityEnabled(store), false);
});

test('webPreferences degrades gracefully when storage throws QuotaExceeded or SecurityError', () => {
  const throwingStorage: StorageLike = {
    getItem: () => {
      throw new Error('SecurityError');
    },
    setItem: () => {
      throw new Error('QuotaExceededError');
    },
    removeItem: () => {
      throw new Error('SecurityError');
    },
  };

  assert.equal(readStoredWandMode(throwingStorage), WandPointerMode.AUTO_WAND);
  assert.equal(readStoredAccessibilityEnabled(throwingStorage), false);
  assert.equal(writeStoredWandMode(WandPointerMode.OFF, throwingStorage), false);
  assert.equal(writeStoredAccessibilityEnabled(true, throwingStorage), false);
  assert.doesNotThrow(() => resetWebPreferences(throwingStorage));
});

test('evaluateVideoFrameProcessing handles new frames, brief duplicate skips, frozen stream stalls, and ended tracks', () => {
  const first = evaluateVideoFrameProcessing({
    readyState: 4,
    videoWidth: 640,
    videoHeight: 480,
    trackLive: true,
    currentTime: 0.0,
    lastProcessedVideoTime: -1,
    lastTimeAdvancedAtMs: 0,
    nowMs: 1000,
  });
  assert.equal(first.status, 'new_frame');

  const dup = evaluateVideoFrameProcessing({
    readyState: 4,
    videoWidth: 640,
    videoHeight: 480,
    trackLive: true,
    currentTime: 0.0,
    lastProcessedVideoTime: first.nextProcessedVideoTime,
    lastTimeAdvancedAtMs: first.nextTimeAdvancedAtMs,
    nowMs: 1060,
  });
  assert.equal(dup.status, 'duplicate_skip');

  const stalled = evaluateVideoFrameProcessing({
    readyState: 4,
    videoWidth: 640,
    videoHeight: 480,
    trackLive: true,
    currentTime: 0.0,
    lastProcessedVideoTime: first.nextProcessedVideoTime,
    lastTimeAdvancedAtMs: first.nextTimeAdvancedAtMs,
    nowMs: 1400,
  });
  assert.equal(stalled.status, 'stalled');

  const ended = evaluateVideoFrameProcessing({
    readyState: 4,
    videoWidth: 640,
    videoHeight: 480,
    trackLive: false,
    currentTime: 0.5,
    lastProcessedVideoTime: 0.4,
    lastTimeAdvancedAtMs: 1400,
    nowMs: 1450,
  });
  assert.equal(ended.status, 'not_ready');
});
