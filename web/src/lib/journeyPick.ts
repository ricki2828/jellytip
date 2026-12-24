// The film a journey offers. Ricki 24-Dec: "journeys can be watched in shuffled order, doesnt always need to be the same one
// watched next": a different unseen film each visit, a started one first. One rule for web, phone and TV
// (contract: shuffled journeys). Pure; tested in web/test/journeyPick.test.ts.
import { stepStableKey } from "./journeyOrder.ts";
import { isPlayable, type JvStep } from "./journeysV1.ts";

export interface PickState {
  /** This visit's film (its key), once picked. */
  pinned: string | null;
  /** Films offered before, newest last (over visits). */
  recent: readonly string[];
  /** His own order of the steps (he moved them): followed, never shuffled. */
  order: readonly string[] | null;
}

const keyAt = (steps: readonly JvStep[], i: number) => stepStableKey(steps[i], i);

/** What can be offered: unseen, playable and not skipped; only skipped ones left: those. */
export function candidates(steps: readonly JvStep[]): number[] {
  const left = steps.flatMap((s, i) => (!s.seen && isPlayable(s.source) ? [i] : []));
  const fresh = left.filter((i) => !steps[i].skipped);
  return fresh.length ? fresh : left;
}

/**
 * The step to offer (null = none left). [rnd] is 0..1. The caller keeps the answer as `pinned` for the visit, so every place
 * that asks shows, and plays, the same film.
 */
export function pickStep(steps: readonly JvStep[], st: PickState, rnd: () => number): number | null {
  const can = candidates(steps);
  if (!can.length) return null;
  // Started and not finished (the server says so for 30 days): goes on with that one, also when another was picked before
  const started = can.filter((i) => steps[i].resume && !steps[i].skipped);
  if (started.length) return started.reduce((a, b) => ((steps[b].resumeAt ?? 0) > (steps[a].resumeAt ?? 0) ? b : a));
  if (st.order?.length) {
    const at = new Map(st.order.map((k, n) => [k, n]));
    const place = (i: number) => at.get(keyAt(steps, i)) ?? st.order!.length + i;
    return can.reduce((a, b) => (place(b) < place(a) ? b : a));
  }
  const pinned = st.pinned == null ? undefined : can.find((i) => keyAt(steps, i) === st.pinned);
  if (pinned !== undefined) return pinned;
  // Not one of the last offered (at most half of what is left, so there is always a choice)
  const lately = new Set(st.recent.slice(-Math.floor(can.length / 2) || st.recent.length));
  const pool = can.filter((i) => !lately.has(keyAt(steps, i)));
  const from = pool.length ? pool : can;
  return from[Math.min(from.length - 1, Math.floor(rnd() * from.length))];
}

/** The list of offered films with [key] as the newest, each once; [max] kept. */
export function offered(recent: readonly string[], key: string, max: number): string[] {
  return [...recent.filter((k) => k !== key), key].slice(-Math.max(1, max));
}
