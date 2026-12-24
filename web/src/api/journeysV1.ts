// Journeys v1 calls (contract ~/ai/state/fleet/jellytip-journeys-v1-spec.md). Every route needs the person's own Jellyfin token,
// so they all go through companionCall (native HTTP in the phone app: the JSON routes send no CORS headers).
//
// Session memo, per person: the list and each opened journey are kept so Back paints the same page with no request and no
// re-rank (Ricki 21-Nov). They go stale after 10 min, when something was played ("jellytip-watched") and after this person's own
// start / remove / drop; a stale memo still paints at once and the refetch is merged with stable() so cards keep their places.
// Only a 404 means "not there", and only the LIST route's own "no such route" 404 (lib isRouteMissing) is remembered (for the
// 10 min memo window, then asked again). A 404 for one journey id ("that journey is gone") is shown but never remembered: the next visit asks again (TV Svc:85-94).
// Every other failure retries with backoff (5 s doubling to 5 min) while a screen is listening, paused in a hidden tab, and is
// never remembered.
import { useEffect, useRef, useState, useSyncExternalStore } from "react";
import { companionCall } from "./companionCall";
import { COMPANION_BASE } from "./companion";
import { uid } from "./jellyfin";
import {
  apiId, activeRetryMs, heroJourneyIds, heroJourneyOrder, heroJourneyPick, askFromReply, createWrites, getBody, unskipped, listOutcome, memoFresh, shouldFetch, loadOutcome, nowIndex, parseHome, parseJourney, parseSummary, retryMs, stableHome, statusAfter, withSkipped,
  type JvAsk, type JvHome, type JvJourney, type JvStep, type JvSummary,
} from "../lib/journeysV1";
import { readJourneyOrder, stepStableKey } from "../lib/journeyOrder";
import { candidates, offered, pickStep } from "../lib/journeyPick";

export type Load<T> = { kind: "ok"; value: T } | { kind: "missing" } | { kind: "failed"; status: number };

const base = () => COMPANION_BASE;
const me = () => uid();

// ---------- memo ----------

interface Memo<T> {
  uid: string;
  at: number;
  stale: boolean;
  value: T | null;
  /** A 404 for this person: the list route is not there (kept for the 10 min memo window), or this journey is gone (`gone`). */
  missing: boolean;
  /** This journey is gone (404 for its id): painted as such, never remembered (not fresh, so every visit asks again). */
  gone?: boolean;
}

let homeMemo: Memo<JvHome> | null = null;
const journeyMemo = new Map<string, Memo<JvJourney>>();
const listeners = new Set<() => void>();
let version = 0;
const changed = () => {
  version++;
  for (const l of [...listeners]) l();
};
export const onJourneysChange = (cb: () => void) => {
  listeners.add(cb);
  return () => void listeners.delete(cb);
};

if (typeof window !== "undefined") {
  window.addEventListener("jellytip-session", () => {
    homeMemo = null;
    journeyMemo.clear();
    changed();
  });
  // Something was played or finished: progress may have moved. Keep what is there (Back paints it), refetch behind it.
  window.addEventListener("jellytip-watched", () => {
    if (homeMemo) homeMemo.stale = true;
    for (const m of journeyMemo.values()) m.stale = true;
  });
}

const fresh = (m: Memo<unknown> | null | undefined, u: string) => memoFresh(m, u, Date.now());
const mine = <T,>(m: Memo<T> | null | undefined, u: string): Memo<T> | null => (m && m.uid === u ? m : null);

export const peekHome = (): Memo<JvHome> | null => mine(homeMemo, me());
export const peekJourney = (id: string): Memo<JvJourney> | null => mine(journeyMemo.get(id), me());
/** This person's memo of a journey, if it is fresh (not marked stale, younger than the window). */
export const freshJourney = (id: string): JvJourney | null => {
  const m = journeyMemo.get(id);
  return fresh(m, me()) ? m!.value : null;
};

// ---------- the film a journey offers (lib/journeyPick) ----------

/** This visit's film per person and journey: a page load, so Back and every screen show the same one. */
const pins = new Map<string, string>();
const OFFERED_KEY = (u: string, id: string) => `jt.jvOffered.${u}.${id}`;
const RECENT_MAX = 100;
function readOffered(u: string, id: string): string[] {
  try {
    const v = JSON.parse(window.localStorage.getItem(OFFERED_KEY(u, id)) ?? "[]");
    return Array.isArray(v) ? v.filter((x): x is string => typeof x === "string") : [];
  } catch {
    return [];
  }
}

/**
 * The index of the step this journey offers now; null = nothing left. The ONE answer for the Home slide, the hub hero, the card
 * line, the marked step on the path and Play. Picked on the first ask of a visit, kept while it can still be offered.
 */
export function offeredIndex(j: JvJourney): number | null {
  const u = me() ?? "anon";
  const id = j.summary.id;
  const pin = `${u}|${id}`;
  const order = readJourneyOrder(u, id);
  const recent = readOffered(u, id);
  const i = pickStep(j.steps, { pinned: pins.get(pin) ?? null, recent, order }, Math.random);
  if (i == null) return null;
  const key = stepStableKey(j.steps[i], i);
  if (pins.get(pin) !== key) {
    pins.set(pin, key);
    if (!order) {
      try {
        window.localStorage.setItem(OFFERED_KEY(u, id), JSON.stringify(offered(recent, key, Math.min(RECENT_MAX, candidates(j.steps).length))));
      } catch {
        // private mode / storage full: a film may come back sooner
      }
    }
  }
  return i;
}

/** The offered film's title for a card, when the journey's steps are at hand; undefined = not known yet. */
export function offeredTitle(id: string): string | null | undefined {
  const j = peekJourney(id)?.value;
  if (!j) return undefined;
  const i = offeredIndex(j);
  return i == null ? null : j.steps[i].title;
}

// ---------- reads ----------

export async function fetchHome(): Promise<Load<JvHome>> {
  const u = me();
  const r = await companionCall("GET", "v1/journeys", undefined, { timeoutMs: 12_000 });
  if (u !== me()) return { kind: "failed", status: 0 }; // signed out / switched meanwhile
  const outcome = listOutcome(r.status, r.data);
  if (outcome === "missing") {
    homeMemo = { uid: u, at: Date.now(), stale: false, value: null, missing: true };
    changed();
    return { kind: "missing" };
  }
  const h = outcome === "ok" ? parseHome(r.data, base()) : null;
  if (!h) return { kind: "failed", status: r.status === 200 ? 0 : r.status }; // an unreadable answer is a failure, not "missing"
  const old = mine(homeMemo, u)?.value ?? null;
  const merged = stableHome(old, h);
  homeMemo = { uid: u, at: Date.now(), stale: false, value: merged, missing: false };
  changed();
  return { kind: "ok", value: merged };
}

export async function fetchJourney(id: string, timeoutMs = 12_000): Promise<Load<JvJourney>> {
  const u = me();
  const r = await companionCall("GET", `v1/journeys/${apiId(id)}`, undefined, { timeoutMs });
  if (u !== me()) return { kind: "failed", status: 0 };
  const outcome = loadOutcome(r.status);
  if (outcome === "missing") {
    journeyMemo.set(id, { uid: u, at: Date.now(), stale: false, value: null, missing: true, gone: true });
    changed();
    return { kind: "missing" };
  }
  const parsed = outcome === "ok" ? parseJourney(r.data, base()) : null;
  if (!parsed) return { kind: "failed", status: r.status === 200 ? 0 : r.status };
  // Guard by id (case aside): an answer naming another journey is never shown as this one, and it is not worth asking again
  // forever either: it reads as "not there"
  if (parsed.summary.id.toLowerCase() !== id.toLowerCase()) {
    journeyMemo.set(id, { uid: u, at: Date.now(), stale: false, value: null, missing: true, gone: true });
    changed();
    return { kind: "missing" };
  }
  const j = { ...parsed, summary: { ...parsed.summary, id } };
  journeyMemo.set(id, { uid: u, at: Date.now(), stale: false, value: j, missing: false });
  changed();
  return { kind: "ok", value: j };
}

/** Load state for a screen: the memo at once, a fetch when there is none or it is stale, retries with backoff on failure. */
export interface LoadState<T> {
  value: T | null;
  missing: boolean;
  /** Failures in a row (0 = none); the screen says "Couldn't load" while > 0 and nothing is shown. */
  failures: number;
  /** Status of the last failed answer (0 = unreachable). */
  status: number;
  retryNow: () => void;
  /** A manual retry is in flight (the Retry button says "Retrying…"). */
  retrying: boolean;
}

function useBackoff<T>(key: string | null, peek: () => Memo<T> | null, fetcher: () => Promise<Load<T>>): LoadState<T> {
  // Re-read the memo whenever it changes (own actions, a refetch, a session switch)
  const v = useSyncExternalStore(onJourneysChange, () => version);
  const [failures, setFailures] = useState(0);
  const [status, setStatus] = useState(0);
  const [tick, setTick] = useState(0);
  const [retrying, setRetrying] = useState(false);
  // A manual Retry asks even when the memo is fresh (an empty list is a fresh answer, and the person wants a new one)
  const force = useRef(false);
  useEffect(() => {
    let alive = true;
    let timer: number | undefined;
    let n = 0;
    setFailures(0);
    if (key == null) return;
    const m = peek();
    const forced = force.current;
    force.current = false;
    if (!shouldFetch(!!m && fresh(m, me()), forced)) return; // Back within the window: what is there is what was there
    const onVisible = () => {
      if (document.hidden) return;
      document.removeEventListener("visibilitychange", onVisible);
      if (alive) run();
    };
    const fire = () => {
      if (!alive) return;
      if (document.hidden) return document.addEventListener("visibilitychange", onVisible);
      run();
    };
    function run() {
      void fetcher().then((r) => {
        if (!alive) return;
        setRetrying(false);
        if (r.kind === "failed") {
          n++;
          setStatus(r.status);
          setFailures(n);
          timer = window.setTimeout(fire, retryMs(n));
        } else setFailures(0);
      });
    }
    run();
    return () => {
      alive = false;
      window.clearTimeout(timer);
      document.removeEventListener("visibilitychange", onVisible);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key, tick]);
  useEffect(() => setRetrying(false), [key]);
  void v;
  const m = key == null ? null : peek();
  // A real stale mark while the screen is up (own start / remove / drop, a skip that didn't save): ask again. Back never
  // lands here with a stale mark of its own making: a fresh memo paints as it is.
  // Only a mark that arrives while mounted: on mount, a stale memo is already being fetched by the load effect above.
  const staleNow = !!m?.stale;
  const wasStale = useRef(staleNow);
  useEffect(() => {
    if (staleNow && !wasStale.current && key != null) setTick((t) => t + 1);
    wasStale.current = staleNow;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [staleNow]);
  const retryNow = () => {
    force.current = true;
    setRetrying(true);
    setTick((t) => t + 1);
  };
  return { value: m?.value ?? null, missing: !!m?.missing, failures, status, retrying, retryNow };
}

export const useJourneysHome = (): LoadState<JvHome> => useBackoff(`home:${me()}`, peekHome, fetchHome);
/** One journey; null = nothing to load (no request). */
export const useJourney = (id: string | null): LoadState<JvJourney> =>
  useBackoff(id == null ? null : `j:${me()}:${id}`, () => (id == null ? null : peekJourney(id)), () => fetchJourney(id ?? ""));

// ---------- Home hero slide: one of his active journeys ----------

/**
 * Which of his active journeys the slide shows: the next one on each visit (a page load), the same one for the whole visit so
 * Back to Home finds the slide it left. Counted per person on this browser; storage that fails just starts from the first.
 */
let heroTurn: { uid: string; n: number; id: string | null } | null = null;
const TURN_KEY = (u: string) => `jt.journeyHeroTurn.${u}`;
function turnFor(u: string): number {
  if (heroTurn?.uid === u) return heroTurn.n;
  let n = 0;
  try {
    const raw = Number(window.localStorage.getItem(TURN_KEY(u)));
    n = Number.isSafeInteger(raw) && raw >= 0 ? raw : 0;
    window.localStorage.setItem(TURN_KEY(u), String((n + 1) % 1_000_000));
  } catch {
    // private mode / storage off: every visit shows the first
  }
  heroTurn = { uid: u, n, id: null };
  return n;
}

/** Whether a journey's loaded detail has a playable step tonight: undefined while it is not loaded. */
function hasStepTonight(id: string): boolean | undefined {
  const m = peekJourney(id);
  if (!m) return undefined;
  if (!m.value) return m.missing ? false : undefined; // gone for good: skipped, not waited for
  const j = m.value;
  return j.summary.status === "active" && nowIndex(j.steps) != null;
}

/** The journeys to try for the slide, in order: this visit's pick first (it stays while it is valid), then the others in turn. */
function heroOrder(u: string, h: JvHome | null): string[] {
  if (!h) return []; // nothing known yet: do not pick (and do not forget the pick)
  const n = turnFor(u);
  const pinned = heroTurn?.uid === u ? heroTurn.id : null;
  return heroJourneyOrder(heroJourneyIds(h), pinned, n);
}

/**
 * This visit's journey. Once picked it stays for the visit while it is still one of his active journeys with something to
 * play, whatever the list's order becomes (playing it moves it to the front); paused / removed / finished, or its detail no
 * longer has a step tonight (its last step skipped here): the next candidate takes over and becomes the pick.
 */
function heroJourney(u: string, h: JvHome | null): JvSummary | null {
  const id = heroJourneyPick(heroOrder(u, h), hasStepTonight);
  if (heroTurn?.uid === u && id) heroTurn.id = id;
  return id && h ? h.journeys[id] ?? null : null;
}

/**
 * Home: this visit's journey of whoever is signed in, with its detail (tonight's step, art, what to play). Quiet: a failure
 * keeps what was there for this person and shows nothing. Resolves with the status of a failed answer (0 = unreachable) so the
 * caller can retry, or null when nothing failed.
 */
export async function refreshActive(): Promise<number | null> {
  const u = me();
  if (!u) return null;
  let failed: number | null = null;
  if (!fresh(homeMemo, u)) {
    const r = await fetchHome().catch((): Load<JvHome> => ({ kind: "failed", status: 0 }));
    if (r.kind === "failed") failed = r.status;
  }
  const h = mine(homeMemo, u)?.value ?? null;
  // Walk the candidates: fetch each one's detail until one has a step tonight (at most the list, once; a failed fetch stops the walk)
  for (const id of heroOrder(u, h)) {
    if (!fresh(journeyMemo.get(id), u)) {
      const r = await fetchJourney(id).catch((): Load<JvJourney> => ({ kind: "failed", status: 0 }));
      if (r.kind === "failed") return failed ?? r.status;
    }
    if (hasStepTonight(id) !== false) break;
  }
  return failed;
}

export interface ActiveJourney {
  journey: JvJourney;
  now: number;
  step: JvStep;
}

/** The slide's journey: active, with a playable step tonight (recomputed from the steps). Null = no slide. */
export function activeJourney(): ActiveJourney | null {
  const u = me();
  if (!u) return null;
  const a = heroJourney(u, peekHome()?.value ?? null);
  if (!a) return null;
  const j = peekJourney(a.id)?.value;
  if (!j || j.summary.status !== "active") return null;
  const now = offeredIndex(j);
  return now == null ? null : { journey: j, now, step: j.steps[now] };
}

export function useActiveJourney(): ActiveJourney | null {
  useSyncExternalStore(onJourneysChange, () => version);
  // Quiet retries while Home is mounted and the tab is visible: one timer at a time, at most ACTIVE_RETRIES, stopped by unmount,
  // another person, or an answer a wait will not fix (activeRetryMs)
  useEffect(() => {
    const u = me();
    let alive = true;
    let failures = 0;
    let timer: number | undefined;
    const pass = () => {
      if (!alive) return;
      if (document.hidden) {
        document.addEventListener("visibilitychange", onVisible);
        return;
      }
      void refreshActive().then((status) => {
        if (!alive || me() !== u || status == null) return;
        failures++;
        const wait = activeRetryMs(failures, status);
        if (wait != null) timer = window.setTimeout(pass, wait);
      });
    };
    const onVisible = () => {
      if (document.hidden) return;
      document.removeEventListener("visibilitychange", onVisible);
      pass();
    };
    pass();
    return () => {
      alive = false;
      window.clearTimeout(timer);
      document.removeEventListener("visibilitychange", onVisible);
    };
  }, []);
  return activeJourney();
}

// ---------- writes (the page shows the result at once; a failure is rolled back) ----------

function patchStatus(id: string, status: string) {
  const u = me();
  const jm = mine(journeyMemo.get(id), u);
  if (jm?.value) jm.value = { ...jm.value, summary: { ...jm.value.summary, status } };
  const hm = mine(homeMemo, u);
  if (hm?.value?.journeys[id]) {
    const h = hm.value;
    hm.value = { ...h, journeys: { ...h.journeys, [id]: { ...h.journeys[id], status } }, active: status === "active" ? id : h.active === id ? null : h.active };
    hm.stale = true; // rows move (start -> yours): the list refetches behind what it shows
  }
  changed();
}

/**
 * start | pause | drop. Applied at once; the server's answer (a summary) replaces it when it comes. Resolves with the status:
 * 200 only when it was taken as saved (a 200 with no readable summary is rolled back, so it resolves 0).
 */
// Per person: another profile's unanswered write must not hold this one's Play
const writes = createWrites();
const writeKey = (id: string) => `${me()}:${id}`;
export const journeyAction = (id: string, what: "start" | "pause" | "drop", current: string): Promise<number> => writes.run(writeKey(id), () => writeStatus(id, what, current));
/** The status to play from: `known`, unless a status write is unanswered, then what it settles on. */
export const statusForPlay = (id: string, known: string): Promise<string> => writes.settled(writeKey(id), known, () => peekJourney(id)?.value?.summary.status);

async function writeStatus(id: string, what: "start" | "pause" | "drop", current: string): Promise<number> {
  const u = me();
  const before = mine(homeMemo, u)?.value;
  const wasActive = before?.journeys[id] ? before.active : undefined; // undefined = the list was not touched
  patchStatus(id, statusAfter(current, what));
  const r = await companionCall("POST", `v1/journeys/${apiId(id)}/${what}`, {});
  if (u !== me()) return r.status; // switched person meanwhile: their memo is not ours to patch
  const s = r.status === 200 ? parseSummary(r.data, base()) : null;
  if (s && s.id.toLowerCase() === id.toLowerCase()) {
    patchStatus(id, s.status);
    markStale(id); // done / skips cleared by start: the steps refetch (now, if the page is up)
  } else {
    // Not saved (offline, 5xx, 409 "only from active"…): put the status back and ask the server what is true
    patchStatus(id, current);
    const hm = mine(homeMemo, u);
    if (wasActive !== undefined && hm?.value) hm.value = { ...hm.value, active: wasActive };
    markStale(id);
  }
  return s && s.id.toLowerCase() === id.toLowerCase() ? 200 : r.status === 200 ? 0 : r.status;
}

/** The journey and the list no longer show what the server has: refetch (now where a screen listens, else on the next visit). */
function markStale(id: string) {
  const u = me();
  const jm = mine(journeyMemo.get(id), u);
  if (jm) jm.stale = true;
  const hm = mine(homeMemo, u);
  if (hm) hm.stale = true;
  changed();
}

/** play | skip of a step. A skip is shown at once (tonight's moves on). */
export async function journeyEvent(id: string, type: "play" | "skip", tmdbId: number | null): Promise<number> {
  if (!tmdbId) return 0;
  const u = me();
  // The step a failed skip puts back (only one this call marked)
  let undo: number | null = null;
  if (type === "skip") {
    const jm = mine(journeyMemo.get(id), u);
    const i = jm?.value?.steps.findIndex((s) => s.tmdbId === tmdbId) ?? -1;
    if (jm?.value && i >= 0) {
      if (!jm.value.steps[i].skipped) undo = i;
      jm.value = { ...jm.value, steps: withSkipped(jm.value.steps, i) };
      changed();
    }
  }
  const status = (await companionCall("POST", `v1/journeys/${apiId(id)}/event`, { type, tmdbId })).status;
  if (u !== me()) return status;
  if (status !== 200) {
    // a skip that didn't save must not stay painted as skipped, even offline (the refetch below can't answer then)
    const jm = mine(journeyMemo.get(id), me());
    if (undo != null && jm?.value?.steps[undo]?.tmdbId === tmdbId) jm.value = { ...jm.value, steps: unskipped(jm.value.steps, undo) };
    markStale(id);
  }
  return status;
}

/** Get it for one step (admin; the server only marks a step gettable for an admin). */
export async function getStep(id: string, steps: JvStep[], index: number): Promise<JvAsk> {
  const r = await companionCall("POST", `v1/journeys/${apiId(id)}/get`, getBody(steps, index), { timeoutMs: 25_000 });
  return askFromReply(r.status, r.data);
}
