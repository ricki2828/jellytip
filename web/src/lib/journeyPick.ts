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
  // Started and not finished (the server says so: 5 minutes in, for 7 days): goes on with that one, also when another was picked before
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
  const keys = new Set(can.map((i) => keyAt(steps, i)));
  const back = Math.floor(can.length / 2);
  const lately = new Set(back ? st.recent.filter((k) => keys.has(k)).slice(-back) : []); // (films seen since take no place)
  const pool = can.filter((i) => !lately.has(keyAt(steps, i)));
  const from = pool.length ? pool : can;
  return from[Math.min(from.length - 1, Math.floor(rnd() * from.length))];
}

/** The list of offered films with [key] as the newest, each once; [max] kept. */
export function offered(recent: readonly string[], key: string, max: number): string[] {
  return [...recent.filter((k) => k !== key), key].slice(-Math.max(1, max));
}

export interface OfferStore {
  recent(user: string, journey: string): string[];
  save(user: string, journey: string, recent: string[]): void;
  /** His own order for this journey, if he made one. */
  order(user: string, journey: string): readonly string[] | null;
}

/** Holds this visit's film per person and journey: the first ask picks, every later one gets the same while it can be offered. */
export function createOffers(store: OfferStore, rnd: () => number, max = 100): (user: string, journey: string, steps: readonly JvStep[]) => number | null {
  const pins = new Map<string, string>();
  return (user, journey, steps) => {
    const pin = `${user}|${journey}`;
    const order = store.order(user, journey);
    const recent = store.recent(user, journey);
    const i = pickStep(steps, { pinned: pins.get(pin) ?? null, recent, order }, rnd);
    if (i == null) return null;
    const key = keyAt(steps, i);
    if (pins.get(pin) !== key) {
      pins.set(pin, key);
      if (!order?.length) store.save(user, journey, offered(recent, key, max));
    }
    return i;
  };
}

/** What Play on a button that names a film starts: that film, or null when it was seen or went away meanwhile (then no other one). */
export function playIndex(steps: readonly JvStep[], shown: string): number | null {
  const i = steps.findIndex((s, n) => !s.seen && isPlayable(s.source) && keyAt(steps, n) === shown);
  return i >= 0 ? i : null;
}

/** Whose steps the Journeys page still asks for: his own journeys without a fresh answer (old steps would offer a film just watched); the hero loads itself. */
export const stepsToLoad = (yours: readonly string[], hero: string | null, isFresh: (id: string) => boolean): string[] => yours.filter((id) => id !== hero && !isFresh(id));
