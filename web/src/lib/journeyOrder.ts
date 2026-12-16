// Pure helpers for Journeys Monograph: playable-only filmstrip filtering + custom step reordering.
import type { JvStep } from "./journeysV1";

export interface IndexedStep {
  step: JvStep;
  /** Original server index (needed by playStep / ask). */
  origIndex: number;
  key: string;
}

export function stepStableKey(st: JvStep, fallbackIndex: number): string {
  if (st.tmdbId) return `tmdb:${st.tmdbId}`;
  if (st.itemId) return `jf:${st.itemId}`;
  if (st.iptv?.id) return `iptv:${st.iptv.id}`;
  return `idx:${fallbackIndex}:${st.title}`;
}

/** Playable = content the viewer actually has (Library or IPTV). Missing / gettable stay out of the main filmstrip. */
export function isPlayableStep(st: JvStep): boolean {
  return st.source === "library" || st.source === "iptv";
}

/** Reorder indexed steps according to a saved key sequence; unknown keys are ignored, new steps append in original order. */
export function applyStepOrder(items: IndexedStep[], savedKeys: readonly string[] | null): IndexedStep[] {
  if (!savedKeys || !savedKeys.length) return items;
  const byKey = new Map(items.map((x) => [x.key, x]));
  const out: IndexedStep[] = [];
  const used = new Set<string>();
  for (const k of savedKeys) {
    const hit = byKey.get(k);
    if (hit && !used.has(k)) {
      used.add(k);
      out.push(hit);
    }
  }
  for (const x of items) {
    if (!used.has(x.key)) out.push(x);
  }
  return out;
}

/** Move an item at `index` by `delta` (-1 earlier, +1 later). Returns null if out of bounds. */
export function moveKey(keys: readonly string[], index: number, delta: -1 | 1): string[] | null {
  const next = index + delta;
  if (index < 0 || index >= keys.length || next < 0 || next >= keys.length) return null;
  const copy = [...keys];
  const [item] = copy.splice(index, 1);
  copy.splice(next, 0, item);
  return copy;
}

/** Partition steps into playable (ordered for the filmstrip) vs unavailable (collapsed out of the way). */
export function partitionSteps(steps: JvStep[], savedPlayableOrder: readonly string[] | null): {
  playable: IndexedStep[];
  unavailable: IndexedStep[];
} {
  const playableRaw: IndexedStep[] = [];
  const unavailable: IndexedStep[] = [];
  steps.forEach((step, origIndex) => {
    const entry: IndexedStep = { step, origIndex, key: stepStableKey(step, origIndex) };
    if (isPlayableStep(step)) playableRaw.push(entry);
    else unavailable.push(entry);
  });
  return {
    playable: applyStepOrder(playableRaw, savedPlayableOrder),
    unavailable,
  };
}

const storageKey = (userId: string, journeyId: string) => `jellytip.jvOrder.${userId}.${journeyId}`;

export function readJourneyOrder(userId: string, journeyId: string): string[] | null {
  try {
    const raw = localStorage.getItem(storageKey(userId, journeyId));
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) && parsed.every((x) => typeof x === "string") ? parsed : null;
  } catch {
    return null;
  }
}

export function writeJourneyOrder(userId: string, journeyId: string, keys: string[] | null): void {
  try {
    if (!keys || !keys.length) localStorage.removeItem(storageKey(userId, journeyId));
    else localStorage.setItem(storageKey(userId, journeyId), JSON.stringify(keys));
  } catch {
    // ignore quota/private-mode errors
  }
}
