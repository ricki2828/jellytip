// Browser side of trailer previews: waits out the debounce, checks the gate, resolves the source (cached per
// session), and hands back a playable URL. Pure rules live in trailerPreview.ts.
import { useEffect, useState } from "react";
import { JF_BASE, jf, uid, type Item } from "../api/jellyfin";
import { backdropInfo } from "../api/companion";
import { prefsNow } from "../api/me";
import { streamUrl, vodItem } from "../api/iptv";
import { trailerStreamUrl } from "../api/playback";
import { acquirePreview, previewGate, readEnv, settle, type PreviewTarget, type Trigger } from "./trailerPreview";
import { createResolver } from "./trailerResolve";
import { withTrailerStart } from "./trailerStart";
import { libraryTrailerUrl, mayAutoplay, restRemainingMs, REST_MS } from "./heroRest";
import { heroLastInputAt, heroRestTrailers, heroSubscribe, installHeroInput, noteRestTrailer } from "./heroTrailer";

export const TRAILER_DELAY_MS = 2500;
const START_WAIT_MS = 1500;

/** Where a library title's trailer starts and ends when it plays by itself (companion backdrop answer, usually cached by now).
 *  Slow or down = null after START_WAIT_MS: the fixed skip this time, the known start the next. */
export const trailerTrim = (id: string) =>
  Promise.race([
    backdropInfo(id, { priority: "high" }).then((b) => (b ? { startMs: b.trailerStartMs, endMs: b.trailerEndMs } : null), () => null),
    new Promise<null>((r) => setTimeout(() => r(null), START_WAIT_MS)),
  ]);

const resolver = createResolver({
  // jf() throws on failure, so a 401 or a network blip is a transient miss, never "this title has no trailer"
  jf: async (id) => {
    const t = (await jf<Item[]>(`/Users/${uid()}/Items/${id}/LocalTrailers`))[0];
    return t ? trailerStreamUrl(t.Id) : null;
  },
  jfTrim: trailerTrim,
  iptv: async (id) => {
    const a = await vodItem(id);
    return { status: a.status, trailer: a.status === 200 ? a.data?.trailer : null, startMs: a.data?.trailerStartMs, endMs: a.data?.trailerEndMs };
  },
  rel: streamUrl,
});
window.addEventListener("jellytip-session", () => resolver.reset()); // per user (and token in the URL); in-flight asks are orphaned

type Connection = EventTarget & { saveData?: boolean };

/**
 * The URL to preview for `target`, or null. Starts after `delay` of rest on the same target and only when the
 * gate allows (prefs, touch, reduced motion, Save-Data, hidden tab). Changing target cancels the pending start, so titles
 * passed quickly cost nothing. A tab that was hidden at the start retries when it is shown; Save-Data or the autoplay pref
 * turning off stops a preview that is playing.
 *
 * `rest` (the Home hero, rotating or following focus; TV JellytipHeroRest): the trailer also waits until there has been no
 * input for REST_MS, is never an IPTV URL, and at most MAX_REST_TRAILERS start per input (the count starts again on any
 * key, pointer or touch). The carousel keeps turning meanwhile; holding it for the trailer is the caller's (lib/heroTrailer).
 */
export function useTrailerPreview(target: PreviewTarget | null, o: { trigger: Trigger; rest?: boolean; rotating?: boolean; delay?: number } = { trigger: "focus" }): string | null {
  const [url, setUrl] = useState<string | null>(null);
  const key = target ? (target.kind === "direct" ? `direct:${target.key}` : `${target.kind}:${target.id}`) : null;
  useEffect(() => {
    setUrl(null);
    if (!target) return;
    const rest = !!o.rest;
    if (rest) installHeroInput();
    let started = false;
    let rested = false;
    let cancelFetch: (() => void) | null = null;
    let cancelRest: (() => void) | null = null;
    const gate = () => previewGate({ autoplayPref: prefsNow()?.playback.trailerAutoplay, env: readEnv(), trigger: o.trigger, restTrailers: rest ? heroRestTrailers() : undefined, rotating: o.rotating });
    // The resolved address: never an IPTV one for the hero, and the cap counts it only once it really starts
    const give = (u: string | null) => {
      // Library clips only on the rest path (an address under the Jellyfin base); a hidden tab has not started anything (no count, no URL)
      if (u && rest && (!libraryTrailerUrl(u, JF_BASE) || !mayAutoplay(heroRestTrailers()))) u = null;
      if (u && typeof document !== "undefined" && document.visibilityState === "hidden") {
        started = false; // the tab's return starts it (recheck)
        return;
      }
      if (u && rest) noteRestTrailer();
      setUrl(u);
    };
    const begin = () => {
      if (started || !gate().ok) return;
      started = true;
      if (target.kind === "direct") give(target.url);
      else cancelFetch = resolver.start(target, give);
    };
    const stop = () => {
      cancelFetch?.();
      cancelFetch = null;
      started = false;
      setUrl(null);
    };
    // Rested = the delay passed on this target and (hero) no input for REST_MS; an input during the wait starts the wait again
    const whenRested = (ms: number) => {
      cancelRest?.();
      cancelRest = settle(ms, () => {
        const left = rest ? restRemainingMs(Date.now(), heroLastInputAt(), REST_MS) : 0;
        if (left > 0) return whenRested(left);
        rested = true;
        begin();
      });
    };
    whenRested(o.delay ?? TRAILER_DELAY_MS);
    const recheck = () => {
      if (!rested) return;
      const g = gate();
      if (g.ok) {
        // an input lifted the cap: wait for quiet again before starting
        if (rest && !started && restRemainingMs(Date.now(), heroLastInputAt(), REST_MS) > 0) {
          rested = false;
          whenRested(REST_MS);
        } else begin();
      } else if (started && g.reason !== "hidden" && g.reason !== "rest-cap") stop(); // hidden only pauses the video; the cap never stops one playing
    };
    const conn = (navigator as Navigator & { connection?: Connection }).connection;
    document.addEventListener("visibilitychange", recheck);
    window.addEventListener("jellytip-prefs", recheck);
    conn?.addEventListener?.("change", recheck);
    const offHero = rest ? heroSubscribe(recheck) : null;
    return () => {
      cancelRest?.();
      cancelFetch?.();
      offHero?.();
      document.removeEventListener("visibilitychange", recheck);
      window.removeEventListener("jellytip-prefs", recheck);
      conn?.removeEventListener?.("change", recheck);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key, o.rest, o.rotating, o.trigger]);
  return url;
}

/** While `url` is set: holds the single preview slot (a later preview stops this one via `stop`) and reports a hidden tab so the caller can pause. */
export function usePreviewLifecycle(id: string, url: string | null, stop: () => void): { hidden: boolean } {
  const [hidden, setHidden] = useState(() => typeof document !== "undefined" && document.visibilityState === "hidden");
  useEffect(() => {
    const on = () => setHidden(document.visibilityState === "hidden");
    document.addEventListener("visibilitychange", on);
    return () => document.removeEventListener("visibilitychange", on);
  }, []);
  useEffect(() => {
    if (!url) return;
    return acquirePreview(id, stop);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [id, url]);
  return { hidden };
}
