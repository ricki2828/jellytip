// "Tonight" timeline: GET /v1/me/tonight/timeline?tz=<IANA>. The caller's own evening; no provider request, no stream.
// One request per Home visit (a result stays for 60 s; concurrent callers share one in-flight request). 404 = the server has no
// such route: no row, remembered 5 minutes. A failure is never stored as "empty": no row, and a bounded quiet retry with the
// shared backoff while Home is mounted. Cleared on a person switch; a late answer for the previous person is dropped.
import { useEffect, useRef, useState } from "react";
import { companionCall } from "./companionCall";
import { getSession } from "./jellyfin";
import { afterStartup } from "../lib/startup";
import { backoffMs } from "../lib/retry";
import { deviceZone } from "../lib/recap";
import { FRESH_MS, liveAt, MISSING_MS, nextChange, parseTimeline, RETRY_TRIES, rowExpired, STALE_ASK_MS, type Timeline, type TimelineReply } from "../lib/tonightTimeline";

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
export function loadTimeline(force = false): Promise<TimelineReply | null> {
  if (!getSession()?.userId) return Promise.resolve({ kind: "signedout" });
  const now = Date.now();
  if (missingAt && now - missingAt < MISSING_MS) return Promise.resolve({ kind: "missing" });
  if (!force && val && now - val.at < FRESH_MS) return Promise.resolve(val.r);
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

/** The timeline to show on Home, or null (nothing, failed, kids, 404, another person's, or over for the night). One ask per mount;
 *  after a failure a bounded number of quiet retries with the shared backoff. No polling: one timeout at the next moment the
 *  picture changes (a game starts, a chip ends); when the last slot is over, one fresh ask; and one fresh ask when the tab
 *  becomes visible again with an answer older than 10 minutes. */
export function useTonightTimeline(): Timeline | null {
  const [r, setR] = useState<TimelineReply | null>(null);
  const [now, setNow] = useState(() => Date.now());
  const [who, setWho] = useState(0);
  const askRef = useRef<((force?: boolean) => void) | null>(null);
  const okAt = useRef(0);
  useEffect(() => {
    let alive = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let fails = 0;
    const ask = (force = false) => {
      clearTimeout(timer);
      void loadTimeline(force).then((x) => {
        if (!alive || !x) return; // null = the person changed meanwhile
        if (x.kind === "ok") (fails = 0), (okAt.current = Date.now());
        // a failed REFRESH keeps the row already shown (it still hides itself by time); a first-time failure shows nothing
        setR((p) => (x.kind === "error" && p?.kind === "ok" ? p : x));
        setNow(Date.now());
        if (x.kind === "error" && ++fails < RETRY_TRIES) timer = setTimeout(() => ask(force), backoffMs(fails));
      });
    };
    askRef.current = ask;
    const seen = () => {
      if (document.visibilityState === "visible" && okAt.current && Date.now() - okAt.current > STALE_ASK_MS) ask(true);
    };
    document.addEventListener("visibilitychange", seen);
    // Left open on Home: ask again when the answer is over 10 minutes old (a cached, local answer; no stream, no provider call)
    const again = setInterval(seen, STALE_ASK_MS + 5_000);
    void afterStartup().then(() => alive && ask());
    return () => {
      alive = false;
      askRef.current = null;
      clearTimeout(timer);
      clearInterval(again);
      document.removeEventListener("visibilitychange", seen);
    };
  }, [who]);
  useEffect(() => {
    const clear = () => {
      okAt.current = 0;
      setR(null); // the previous person's row is never shown to the next
      setWho((n) => n + 1);
    };
    window.addEventListener("jellytip-session", clear);
    return () => window.removeEventListener("jellytip-session", clear);
  }, []);
  // ONE timeout at a time, at the next boundary; chained by `now`. After the last boundary nothing is scheduled.
  useEffect(() => {
    if (r?.kind !== "ok") return;
    const at = nextChange(Date.now(), r.t);
    if (at == null) return;
    const id = setTimeout(() => {
      const t = Date.now();
      setNow(t);
      if (rowExpired(t, r.t)) askRef.current?.(true);
    }, Math.min(Math.max(at - Date.now(), 0) + 50, 2 ** 31 - 1));
    return () => clearTimeout(id);
  }, [r, now]);
  return r?.kind === "ok" ? liveAt(now, r.t) : null;
}
