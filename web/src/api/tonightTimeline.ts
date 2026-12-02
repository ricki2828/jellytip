// "Tonight" timeline: GET /v1/me/tonight/timeline?tz=<IANA>. The caller's own evening; no provider request, no stream.
// One request per Home visit (a result stays for 60 s; concurrent callers share one in-flight request). 404 = the server has no
// such route: no row, remembered 5 minutes. A failure is never stored as "empty": no row, and a bounded quiet retry with the
// shared backoff while Home is mounted. Cleared on a person switch; a late answer for the previous person is dropped.
import { useEffect, useState } from "react";
import { companionCall } from "./companionCall";
import { getSession } from "./jellyfin";
import { afterStartup } from "../lib/startup";
import { backoffMs } from "../lib/retry";
import { deviceZone } from "../lib/recap";
import { FRESH_MS, MISSING_MS, parseTimeline, RETRY_TRIES, showRow, type Timeline, type TimelineReply } from "../lib/tonightTimeline";

const EVENT = "jellytip-tonighttl";
let val: { r: TimelineReply; at: number } | null = null;
let missingAt = 0;
let inflight: Promise<TimelineReply | null> | null = null;
let gen = 0;

window.addEventListener("jellytip-session", () => {
  gen++;
  val = null;
  missingAt = 0;
  inflight = null;
  window.dispatchEvent(new Event(EVENT));
});

/** null = the person changed while it was loading (drop the answer). */
export function loadTimeline(): Promise<TimelineReply | null> {
  if (!getSession()?.userId) return Promise.resolve({ kind: "signedout" });
  const now = Date.now();
  if (missingAt && now - missingAt < MISSING_MS) return Promise.resolve({ kind: "missing" });
  if (val && now - val.at < FRESH_MS) return Promise.resolve(val.r);
  if (inflight) return inflight;
  const g = gen;
  const tz = deviceZone();
  const q = tz ? `?tz=${encodeURIComponent(tz)}` : "";
  const p = companionCall("GET", `v1/me/tonight/timeline${q}`, undefined, { timeoutMs: 15_000 })
    .then((a): TimelineReply | null => {
      if (g !== gen) return null;
      const r = parseTimeline(a.status, a.data);
      if (r.kind === "missing") missingAt = Date.now();
      else if (r.kind === "ok") val = { r, at: Date.now() }; // only a real answer is kept; a failure is not
      window.dispatchEvent(new Event(EVENT));
      return r;
    })
    .finally(() => {
      if (g === gen) inflight = null;
    });
  inflight = p;
  return p;
}

/** The timeline to show on Home, or null (nothing, failed, kids, 404, another person's). One ask per mount; after a failure
 *  a bounded number of quiet retries with the shared backoff. */
export function useTonightTimeline(): Timeline | null {
  const [r, setR] = useState<TimelineReply | null>(null);
  const [who, setWho] = useState(0);
  useEffect(() => {
    let alive = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let fails = 0;
    const ask = () =>
      void loadTimeline().then((x) => {
        if (!alive || !x) return; // null = the person changed meanwhile
        setR(x);
        if (x.kind === "error" && ++fails < RETRY_TRIES) timer = setTimeout(ask, backoffMs(fails));
      });
    void afterStartup().then(() => alive && ask());
    return () => {
      alive = false;
      clearTimeout(timer);
    };
  }, [who]);
  useEffect(() => {
    const clear = () => {
      setR(null); // the previous person's row is never shown to the next
      setWho((n) => n + 1);
    };
    window.addEventListener("jellytip-session", clear);
    return () => window.removeEventListener("jellytip-session", clear);
  }, []);
  return showRow(r) ? r.t : null;
}
