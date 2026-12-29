// Pure helpers for Journeys Monograph: playable-only filmstrip filtering + custom step reordering.
import { hoursMinutes } from "./epLength.ts";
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

/** The indices of `steps`, films already seen after the unseen ones (Ricki 17-Dec and 24-Dec; the TV's JourneyOrder.watchedLast). */
export const seenLast = (steps: readonly JvStep[]): number[] => {
  const all = steps.map((_, i) => i);
  return [...all.filter((i) => !steps[i].seen), ...all.filter((i) => steps[i].seen)];
};

// ---------- one journey as a choice of films (the TV's JourneyChoice.kt) ----------

/** Every film of the journey, each in one group. */
export interface JourneyGroups {
  /** Can be played now and not seen; the skipped ones last. */
  ready: IndexedStep[];
  /** Seen, also when it can't be played here any more. */
  watched: IndexedStep[];
  /** Not seen and not playable. */
  missing: IndexedStep[];
}

export function journeyGroups(steps: readonly JvStep[], saved: readonly string[] | null): JourneyGroups {
  const all = applyStepOrder(steps.map((step, origIndex) => ({ step, origIndex, key: stepStableKey(step, origIndex) })), saved);
  const unseen = all.filter((x) => !x.step.seen);
  const ready = unseen.filter((x) => isPlayableStep(x.step));
  return {
    ready: [...ready.filter((x) => !x.step.skipped), ...ready.filter((x) => x.step.skipped)],
    watched: all.filter((x) => x.step.seen),
    missing: unseen.filter((x) => !isPlayableStep(x.step)),
  };
}

export const PICK_ANY = "Pick any unseen film";
/** A real series of films is not a free choice, and one film is none. */
export const choiceLine = (kind: string, g: JourneyGroups): string | null => (g.ready.length > 1 && kind !== "franchise" ? PICK_ANY : null);

/** Where a series of films goes on; null when the order says nothing (any more). */
export function orderNote(kind: string, steps: readonly JvStep[]): string | null {
  const unseen = kind === "franchise" ? steps.filter((s) => !s.seen) : [];
  if (unseen.length < 2) return null;
  return isPlayableStep(unseen[0])
    ? `These films follow each other: start with ${unseen[0].title}`
    : `These films follow each other. ${unseen[0].title} comes first, and it is not in the library.`;
}

/** "6h 4m total"; "about 40h total" when a few films don't say how long they are; null when more than a quarter don't. */
export function totalTime(films: readonly IndexedStep[]): string | null {
  const known = films.flatMap((f) => (f.step.runtimeMin && f.step.runtimeMin > 0 ? [f.step.runtimeMin] : []));
  if (!known.length) return null;
  const sum = known.reduce((a, b) => a + b, 0);
  if (known.length === films.length) return hoursMinutes(sum) + (films.length > 1 ? " total" : "");
  if (known.length * 4 < films.length * 3) return null;
  const hours = Math.round(((sum / known.length) * films.length) / 60);
  return hours < 1 ? null : `about ${hours}h total`;
}

export const READY_LEAD = "Ready to watch tonight";
/** Beside READY_LEAD: "3 unseen (6h 4m total)"; "" when nothing is ready. */
export function readyLine(ready: readonly IndexedStep[]): string {
  const t = totalTime(ready);
  return ready.length ? `${ready.length} unseen${t ? ` (${t})` : ""}` : "";
}

/** "6 films · 3 unseen ready · 2 watched · 1 not in library": the parts add up to the films. */
export function groupCounts(g: JourneyGroups): string {
  const total = g.ready.length + g.watched.length + g.missing.length;
  const part = (n: number, w: string) => (n > 0 ? `${n} ${w}` : null);
  return [total === 1 ? "1 film" : `${total} films`, part(g.ready.length, "unseen ready"), part(g.watched.length, "watched"), part(g.missing.length, "not in library")].filter(Boolean).join(" · ");
}

/** Title and explanation in the place of the films when none is ready. */
export function nothingReady(g: JourneyGroups): [string, string] {
  if (!g.missing.length && g.watched.length) return ["You have watched every film here", g.watched.some((x) => isPlayableStep(x.step)) ? "Choose one below to watch it again." : "None of them is in the library now."];
  if (!g.missing.length) return ["This journey has no films", "There is nothing to show here yet."];
  if (g.missing.some((x) => x.step.source === "gettable")) return ["No unseen film is ready", "Request one below. It shows up here when it's downloaded."];
  return ["No unseen film is ready", "A film shows up here when it is in the library."];
}

/** Whether a ready film can trade places with its neighbour: skipped ones stay behind the others, so not across that line. */
export function canMoveReady(ready: readonly IndexedStep[], index: number, delta: -1 | 1): boolean {
  const a = ready[index];
  const b = ready[index + delta];
  return !!a && !!b && a.step.skipped === b.step.skipped;
}

/**
 * The order to save after the ready films were moved into `moved`: they take each other's places, every other playable film keeps
 * its own. Null = the journey's own order again.
 */
export function orderAfterMove(steps: readonly JvStep[], saved: readonly string[] | null, moved: readonly string[]): string[] | null {
  const own = steps.map((step, origIndex) => ({ step, origIndex, key: stepStableKey(step, origIndex) })).filter((x) => isPlayableStep(x.step));
  // Skipped films only take each other's places: they show behind the others, but keep their own place in the order
  const skipped = new Set(own.filter((x) => x.step.skipped).map((x) => x.key));
  const next = { open: moved.filter((k) => !skipped.has(k)), skipped: moved.filter((k) => skipped.has(k)) };
  const all = applyStepOrder(own, saved).map((x) => (moved.includes(x.key) ? (skipped.has(x.key) ? next.skipped : next.open).shift()! : x.key));
  return all.every((k, i) => k === own[i].key) ? null : all;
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
