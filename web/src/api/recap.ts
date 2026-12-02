// "Your month on Jellytip": GET /v1/me/recap. The caller's own data only. One request per page open (complete months are
// remembered for the visit; a partial month is asked again each time the page opens). 404 = the server doesn't have it: nothing
// is shown and nobody is told. Cleared on a person switch, with a generation guard so a late answer for the previous person
// never reaches the next one. No provider request, no stream.
import { useEffect, useState } from "react";
import { companionCall } from "./companionCall";
import { getSession } from "./jellyfin";
import { afterStartup } from "../lib/startup";
import { backoffMs } from "../lib/retry";
import { cardMonth, deviceZone, dismissKey, monthOf, parseRecap, prevMonth, readDismissed, showCard, type RecapReply } from "../lib/recap";

const EVENT = "jellytip-recap";
const done = new Map<string, RecapReply & { kind: "ok" }>();
const inflight = new Map<string, Promise<RecapReply | null>>();
let missing = false;
let known = false; // some answer has come (an error counts: only a 404 hides the menu entry)
let gen = 0;

window.addEventListener("jellytip-session", () => {
  gen++;
  done.clear();
  inflight.clear();
  missing = false;
  known = false;
  window.dispatchEvent(new Event(EVENT));
});

/** null = the person changed while it was loading (drop the answer). */
export function loadRecap(month: string, opts: { fresh?: boolean } = {}): Promise<RecapReply | null> {
  if (!getSession()?.userId) return Promise.resolve({ kind: "signedout" });
  if (missing) return Promise.resolve({ kind: "missing" });
  const hit = done.get(month);
  if (hit && !opts.fresh) return Promise.resolve(hit);
  const live = inflight.get(month);
  if (live) return live;
  const g = gen;
  const tz = deviceZone();
  const q = `month=${encodeURIComponent(month)}${tz ? `&tz=${encodeURIComponent(tz)}` : ""}`;
  const p = companionCall("GET", `v1/me/recap?${q}`, undefined, { timeoutMs: 20_000 })
    .then((a): RecapReply | null => {
      if (g !== gen) return null;
      const r = parseRecap(a.status, a.data);
      if (r.kind === "missing") missing = true;
      known = true; // ANY answer decides the menu entry: only a 404 hides it (an error is the page's LoadError + Try again)
      if (r.kind === "ok" && !r.recap.partial) done.set(month, r); // a failure or a partial month is never cached
      window.dispatchEvent(new Event(EVENT));
      return r;
    })
    .finally(() => {
      if (g === gen) inflight.delete(month);
    });
  inflight.set(month, p);
  return p;
}

const lastMonth = (now = new Date()) => prevMonth(monthOf(now));

/** Whether the menu entry shows: not while undecided, not when the server doesn't have the feature. One probe per visit, after
 *  startup, for last month (the same request the Home card and the page open on). */
export function useRecapAvailable(): boolean {
  const [, tick] = useState(0);
  useEffect(() => {
    let alive = true;
    const probe = () => !known && !missing && void afterStartup().then(() => alive && !known && !missing && void loadRecap(lastMonth()));
    const on = () => {
      if (!alive) return;
      tick((n) => n + 1);
      probe(); // after a person switch (known cleared) ask again for the new person; an answer sets known, so no loop
    };
    window.addEventListener(EVENT, on);
    probe();
    return () => {
      alive = false;
      window.removeEventListener(EVENT, on);
    };
  }, []);
  return known && !missing;
}

// ---- the Home card: first week of the month only; dismissed per person per month ----
const uid = () => getSession()?.userId ?? "";
function dismissed(): string | null {
  const k = dismissKey(uid());
  try {
    return k ? readDismissed(localStorage.getItem(k)) : null;
  } catch {
    return null;
  }
}
export function dismissRecapCard(month: string) {
  const k = dismissKey(uid());
  try {
    if (k) localStorage.setItem(k, month); // only the newest month is kept: older ones can never show again
  } catch {
    /* private mode: it shows again */
  }
  window.dispatchEvent(new Event(EVENT));
}

const CARD_TRIES = 5; // bounded: 5 s, 10 s, 20 s, 40 s after the first failure
/** { month } when the card should show now, else null. Outside the first week it asks nothing. A failed read retries with the shared
 *  backoff while Home is mounted (bounded); a 404 is final. */
export function useRecapCard(): { month: string } | null {
  const [r, setR] = useState<RecapReply | null>(null);
  const [, tick] = useState(0);
  const [who, setWho] = useState(0); // bumped on a person switch: ask again for the new person
  const now = new Date();
  const m = cardMonth(now);
  useEffect(() => {
    if (!m || dismissed() === m) return;
    let alive = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let fails = 0;
    const ask = () =>
      void loadRecap(m).then((x) => {
        if (!alive || !x) return; // null = the person changed meanwhile
        setR(x);
        if (x.kind === "error" && ++fails < CARD_TRIES) timer = setTimeout(ask, backoffMs(fails));
      });
    void afterStartup().then(() => alive && ask());
    const on = () => alive && tick((n) => n + 1);
    window.addEventListener(EVENT, on);
    return () => {
      alive = false;
      clearTimeout(timer);
      window.removeEventListener(EVENT, on);
    };
  }, [m, who]);
  useEffect(() => {
    const clear = () => {
      setR(null);
      setWho((n) => n + 1);
    };
    window.addEventListener("jellytip-session", clear);
    return () => window.removeEventListener("jellytip-session", clear);
  }, []);
  return m && showCard(now, r, dismissed()) ? { month: m } : null;
}
