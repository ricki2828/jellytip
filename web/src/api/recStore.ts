// The person's recordings, shared by the nav badge, the Home row and the page: one fetch in flight, a short freshness
// window, refreshed on demand (after recording, cancelling) and every minute while something is pending.
import { useEffect, useState } from "react";
import { addRecording, recordings, type Space } from "./iptv";
import { getSession } from "./jellyfin";
import { createScheduler } from "../lib/recSchedule";
import { afterStartup } from "../lib/startup";
import { hasPending, type Rec } from "../lib/recs";
import { startVisiblePoll } from "../lib/visiblePoll";

const EVENT = "jellytip-recs";
const FRESH_MS = 20_000;
const PENDING_REFRESH_MS = 60_000;

let state: Rec[] | null = null; // null = not asked / no recordings service
let spaceState: Space | null = null; // the recorder's storage state from the same answer
let at = 0;
let inflight: Promise<void> | null = null;

export function refreshRecs(force = false): Promise<void> {
  if (inflight) return inflight;
  if (!force && state && Date.now() - at < FRESH_MS) return Promise.resolve();
  inflight = recordings()
    .then((a) => {
      if (a.status === 200 && a.data) {
        state = a.data.recordings as Rec[];
        spaceState = a.data.space ?? null;
        at = Date.now();
        window.dispatchEvent(new Event(EVENT));
      }
    })
    .finally(() => (inflight = null));
  return inflight;
}

window.addEventListener("jellytip-session", () => {
  state = null;
  spaceState = null;
  at = 0;
  window.dispatchEvent(new Event(EVENT));
});

/** Recordings (null until known). `soon`: wait for the first screen to start loading before asking. */
export function useRecs(soon = true): Rec[] | null {
  const [recs, setRecs] = useState(state);
  useEffect(() => {
    let alive = true;
    const on = () => setRecs(state);
    window.addEventListener(EVENT, on);
    void (soon ? afterStartup() : Promise.resolve()).then(() => (alive ? refreshRecs() : undefined));
    return () => {
      alive = false;
      window.removeEventListener(EVENT, on);
    };
  }, [soon]);
  // Something scheduled or recording changes by itself: look again every minute
  const pending = !!recs && hasPending(recs);
  useEffect(() => {
    if (!pending) return;
    return startVisiblePoll(() => void refreshRecs(true), PENDING_REFRESH_MS);
  }, [pending]);
  return recs;
}

/** The recorder's storage state (null until known or when there is no recordings service). Shares the recordings fetch. */
export function useRecSpace(soon = true): Space | null {
  useRecs(soon);
  const [space, setSpace] = useState(spaceState);
  useEffect(() => {
    const on = () => setSpace(spaceState);
    on();
    window.addEventListener(EVENT, on);
    return () => window.removeEventListener(EVENT, on);
  }, []);
  return space;
}

/** Schedule a recording (lib/recSchedule.ts: one POST per channel + start however many taps; a stale pause is re-checked). */
const scheduler = createScheduler({
  space: () => spaceState,
  spaceAt: () => at,
  refresh: () => refreshRecs(true),
  post: (channel, start, own) => addRecording(channel, start, own),
  now: () => Date.now(),
  person: () => getSession()?.userId ?? "",
  recs: () => state,
});
export const scheduleRecording = scheduler.schedule;
/** After a cancel or delete: a repeat Record must post again. */
export const resetScheduling = scheduler.reset;
window.addEventListener("jellytip-session", () => scheduler.reset());
