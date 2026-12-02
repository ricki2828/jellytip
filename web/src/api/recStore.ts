// The person's recordings, shared by the nav badge, the Home row and the page: one fetch in flight, a short freshness
// window, refreshed on demand (after recording, cancelling) and every minute while something is pending.
import { useEffect, useState } from "react";
import { addRecording, recordings, type Space } from "./iptv";
import { recPause } from "../lib/recPause";
import { failureMessage } from "../lib/loadError";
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

/** Schedule a recording. While the recorder is paused for space it says so (plain words) instead of calling and failing. */
export async function scheduleRecording(channel: string, start: number): Promise<{ ok: boolean; message: string }> {
  // A cached pause may be stale (space was freed since): ask the server again before refusing. The server stays the authority.
  if (recPause(spaceState)) await refreshRecs(true);
  const pause = recPause(spaceState);
  if (pause) return { ok: false, message: pause.line };
  const a = await addRecording(channel, start);
  if (a.status === 200 || a.status === 201) {
    void refreshRecs(true);
    return { ok: true, message: [a.data?.warning, "Recording scheduled. It'll appear on Home."].filter(Boolean).join(" ") };
  }
  await refreshRecs(true); // the refusal may be "no space": if the server now says paused, use the same wording
  const now = recPause(spaceState);
  return { ok: false, message: now ? now.line : a.data?.error || failureMessage(a.status) };
}
