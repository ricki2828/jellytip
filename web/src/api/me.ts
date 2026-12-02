// Personalisation on the companion (/v1/me/*; contract "Personalisation API" in ~/ai/plans/jellytip-10x.md). The
// prefs are read once per session and shared by every screen through usePrefs(); a server without the routes (404)
// leaves `available` false and every personalisation control stays hidden.
import { useEffect, useState } from "react";
import { companionCall } from "./companionCall";
import { getSession } from "./jellyfin";
import { backoffMs, classifyStatus } from "../lib/retry";
import { createLoader } from "../lib/prefsLoader";
import { dropLegacySignals, readSignals, writeSignals, type Signal as SignalT } from "../lib/signalsStore";
import { afterStartup } from "../lib/startup";
import { parseFollows, parsePrefs, parseReactions, parseTaste, type Prefs, type Taste } from "../lib/prefs";

export interface PrefsState {
  /** undefined = still asking; false = no personalisation on this server (or signed out). */
  available: boolean | undefined;
  prefs: Prefs | null;
}

let state: PrefsState = { available: undefined, prefs: null };
const EVENT = "jellytip-prefs";

function set(s: PrefsState) {
  state = s;
  window.dispatchEvent(new Event(EVENT));
}

// One transient failure (503, 401 with a session, unreachable) must not turn personalisation off for the session: only
// 404/501 is final (lib/prefsLoader: one request in flight, failures never cached, one backoff retry 5 s to 5 min, an old
// user's answer dropped on sign-in/out).
const loader = createLoader({
  ask: () => companionCall("GET", "v1/me/prefs"),
  classify: classifyStatus,
  onOk: (data) => {
    set({ available: true, prefs: parsePrefs(data) });
    void loadReactions();
  },
  onMissing: () => set({ available: false, prefs: null }),
  onRetry: () => {
    if (!state.prefs) set({ available: undefined, prefs: null }); // prefs already loaded stay (a failed reload after a 409)
  },
  signedIn: () => !!getSession()?.token,
  backoff: backoffMs,
  env: {
    now: () => Date.now(),
    setTimer: (fn, ms) => window.setTimeout(fn, ms),
    clearTimer: (t) => window.clearTimeout(t as number),
    hidden: () => document.hidden,
    onVisible: (cb) => {
      const on = () => {
        if (document.hidden) return;
        document.removeEventListener("visibilitychange", on);
        cb();
      };
      document.addEventListener("visibilitychange", on);
      return () => document.removeEventListener("visibilitychange", on);
    },
  },
});
const load = () => loader.load();

window.addEventListener("jellytip-session", () => {
  loader.reset();
  follows = null;
  set({ available: undefined, prefs: null });
});

/** Load the prefs once the first screen has its content (Home, tiles: nothing waits on them). */
function loadSoon() {
  void afterStartup().then(load);
}

/** `defer`: don't compete with the first screen's requests (Home, tiles); screens that need prefs to render ask now. */
export function usePrefs(opts: { defer?: boolean } = {}): PrefsState {
  const [s, setS] = useState(state);
  const defer = !!opts.defer;
  useEffect(() => {
    const on = () => setS(state);
    window.addEventListener(EVENT, on);
    if (defer) loadSoon();
    else void load();
    on();
    return () => window.removeEventListener(EVENT, on);
  }, [defer]);
  return s;
}

export const prefsNow = () => state.prefs;
/** Prefs, waiting at most `ms` for the first answer (the player must not stall on a slow server). */
export const prefsSoon = (ms = 1500): Promise<Prefs | null> =>
  Promise.race([load(), new Promise((r) => setTimeout(r, ms))]).then(() => state.prefs);
/** Personalisation is on (sync; for many tiles at once without a hook each). Asks the server the first time. */
export const personalOn = () => {
  loadSoon();
  return state.available === true;
};

/** Deep-merged update; returns an error text or null. A 409 (changed elsewhere) reloads and asks to try again. */
export async function savePrefs(patch: Record<string, unknown>): Promise<string | null> {
  const v = state.prefs?.version;
  const a = await companionCall("PATCH", "v1/me/prefs", patch, v != null ? { headers: { "If-Match": String(v) } } : {});
  if (a.status === 200) {
    set({ available: true, prefs: parsePrefs(a.data) });
    window.dispatchEvent(new Event("jellytip-prefs-saved"));
    return null;
  }
  if (a.status === 409) {
    // The server sends the current prefs with the conflict ({code: "version", prefs})
    const cur = a.data && typeof a.data === "object" ? (a.data as { prefs?: unknown }).prefs : undefined;
    if (cur) set({ available: true, prefs: parsePrefs(cur) });
    else {
      await loader.reload();
    }
    return "These settings changed on another device: they're reloaded, try again.";
  }
  return errText(a.status, a.data);
}

function errText(status: number, data: unknown): string {
  const e = data && typeof data === "object" ? (data as { error?: unknown }).error : null;
  if (status === 403 && e === "pin") return "That PIN isn't right.";
  if (status === 429) {
    const ra = data && typeof data === "object" ? Number((data as { retryAfter?: unknown }).retryAfter) : NaN;
    return `Too many tries: wait ${ra > 0 ? Math.max(1, Math.ceil(ra / 60)) : 5} minute${ra > 0 && ra <= 60 ? "" : "s"}.`;
  }
  if (typeof e === "string" && e) return e;
  return status === 0 ? "The server can't be reached." : `Server said ${status}`;
}

// ---------- signals on titles ----------

/** Thumbs and "not interested" have no read route: what this browser said is remembered locally for the buttons. */
type Signal = SignalT;
// Kept per person (lib/signalsStore): the reactions of whoever signed in before are never shown to the next person on this
// browser. The in-memory map is rebuilt from the new person's own key on every sign-in / sign-out.
dropLegacySignals(localStorage);
const signals: Record<string, Signal> = readSignals(localStorage, getSession()?.userId);
const signalsUid = () => getSession()?.userId ?? "";
window.addEventListener("jellytip-session", () => {
  for (const k of Object.keys(signals)) delete signals[k];
  Object.assign(signals, readSignals(localStorage, signalsUid()));
  window.dispatchEvent(new Event("jellytip-signals"));
});
const keepSignals = () => {
  writeSignals(localStorage, signalsUid(), signals);
  window.dispatchEvent(new Event("jellytip-signals"));
};
/** Remember a signal under a non-library key (IPTV titles: see api/iptvTaste.ts) so the buttons show it at once. */
export function rememberSignal(key: string, s: Signal) {
  if (s.thumb || s.notInterested) signals[key] = { thumb: s.thumb, notInterested: s.notInterested };
  else delete signals[key];
  keepSignals();
}
export const signalOf = (itemId: string): Signal => signals[itemId] ?? {};

/** The person's reactions from the server (they follow the person); this device's cache stays as the fallback. */
async function loadReactions() {
  const uid = signalsUid();
  const a = await companionCall("GET", "v1/me/reactions");
  if (a.status !== 200 || uid !== signalsUid()) return; // another person signed in meanwhile: this answer is not theirs
  const r = parseReactions(a.data);
  for (const k of Object.keys(signals)) delete signals[k];
  for (const [id, v] of Object.entries(r.thumbs)) signals[id] = { thumb: v };
  for (const id of r.notInterested) signals[id] = { ...signals[id], notInterested: true };
  keepSignals();
}

export function useSignal(itemId: string): Signal {
  const [, bump] = useState(0);
  useEffect(() => {
    const on = () => bump((n) => n + 1);
    window.addEventListener("jellytip-signals", on);
    return () => window.removeEventListener("jellytip-signals", on);
  }, []);
  return signalOf(itemId);
}

export async function setThumb(itemId: string, value: 1 | -1 | 0): Promise<string | null> {
  const uid = signalsUid();
  const a = await companionCall("POST", "v1/me/thumbs", { itemId, value });
  if (a.status !== 200 && a.status !== 201 && a.status !== 204) return errText(a.status, a.data);
  if (uid !== signalsUid()) return null; // signed out / switched while it was in flight: don't write into the next person's map
  signals[itemId] = { ...signals[itemId], thumb: value === 0 ? undefined : value };
  keepSignals();
  return null;
}

export async function setNotInterested(itemId: string, on: boolean): Promise<string | null> {
  const uid = signalsUid();
  const a = await companionCall(on ? "POST" : "DELETE", "v1/me/not-interested", { itemId });
  if (a.status !== 200 && a.status !== 201 && a.status !== 204) return errText(a.status, a.data);
  if (uid !== signalsUid()) return null;
  signals[itemId] = { ...signals[itemId], notInterested: on || undefined };
  keepSignals();
  return null;
}

// ---------- follows ----------

let follows: Promise<Set<string> | null> | null = null;
export function followed(): Promise<Set<string> | null> {
  if (follows) return follows;
  const p: Promise<Set<string> | null> = companionCall("GET", "v1/me/follows").then((a) => {
    if (a.status === 200) return new Set(parseFollows(a.data));
    if (follows === p && classifyStatus(a.status) !== "missing") follows = null; // not an answer: don't remember it, ask again next time
    return null;
  });
  follows = p;
  return p;
}

export async function setFollow(personId: string, on: boolean): Promise<string | null> {
  const a = await companionCall(on ? "POST" : "DELETE", "v1/me/follow", { personId });
  if (a.status !== 200 && a.status !== 201 && a.status !== 204) return errText(a.status, a.data);
  const s = await followed();
  if (s) on ? s.add(personId) : s.delete(personId);
  return null;
}

// ---------- taste ----------

export async function taste(): Promise<{ status: number; taste: Taste | null }> {
  const a = await companionCall("GET", "v1/me/taste");
  return { status: a.status, taste: a.status === 200 ? parseTaste(a.data) : null };
}

// ---------- spoiler delay (T2.3; server: GET/PUT v1/me/sport/delay, prefs sport.delaySec / sport.alerts) ----------

/** The person's saved delay for one channel (seconds), or null when never calibrated (or the server has no route). */
export async function getChannelDelay(pid: string, sid: string): Promise<number | null> {
  const a = await companionCall("GET", `v1/me/sport/delay?pid=${encodeURIComponent(pid)}&sid=${encodeURIComponent(sid)}`);
  const sec = a.status === 200 && a.data && typeof a.data === "object" ? (a.data as { sec?: unknown }).sec : null;
  return typeof sec === "number" && isFinite(sec) ? sec : null;
}

/** Save the calibrated delay for one channel; returns false when the server could not take it (the caller keeps it locally). */
export async function putChannelDelay(pid: string, sid: string, sec: number | null): Promise<boolean> {
  const a = await companionCall("PUT", "v1/me/sport/delay", { pid, sid, sec });
  return a.status === 200;
}

export const saveSportDelay = (delaySec: number) => savePrefs({ sport: { delaySec } });
export const saveSportAlerts = (alerts: "key" | "all" | "off") => savePrefs({ sport: { alerts } });
