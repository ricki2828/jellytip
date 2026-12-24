// Playing a journey step (the Journeys page, See the path and the Home hero slide). Play is the way in: it opens the player at
// once and, behind it, starts the journey and sends the play event (start clears skips, so it goes first). Films come in shuffled
// order: playing another one than the offered one skips nothing; only the Skip button does.
// Library steps play /play/<itemId>; IPTV steps go the way IPTV details plays a film (#/iptv/play?vod=…), which on the phone
// is the native player. One play at a time: a play holds its gate until the route changes (or 1.5 s), so a double tap sends
// start / play once. An IPTV series step opens its page instead (nothing played yet, so no journey events).
import { useEffect, useSyncExternalStore } from "react";
import { go } from "../lib/router";
import { getItems, uid } from "../api/jellyfin";
import { flashNote } from "../components/TasteButtons";
import { NativePlayer, nativeIptvPlayer } from "../lib/native";
import { isPlayable, journeyPath, oneAtATime, sayWhenSaved, stepPlayPath, TOAST_ADDED, type JvJourney, type JvStep } from "../lib/journeysV1";
import { fetchJourney, freshJourney, journeyAction, journeyEvent, offeredIndex, peekJourney, statusForPlay } from "../api/journeysV1";
import { vodItem } from "../api/iptv";
import { stepStableKey } from "../lib/journeyOrder";
import { filmPath } from "../lib/filmPlace";
import { vodPath } from "../lib/iptvVod";
import { PLACE_NOTE, stillHere } from "./filmPlay";

const gate = oneAtATime();
/** Home / hero Play has its own: its (short) fetch must not swallow a step's Play on the path page. */
const tonightGate = oneAtATime();
const TONIGHT_WAIT_MS = 3_000;
const HOLD_MS = 1_500;

/** Resolves when the route changes or after `ms`, whichever is first: how long a play keeps its gate shut. */
const routeChangeOr = (ms: number) =>
  new Promise<void>((done) => {
    const end = () => {
      window.removeEventListener("hashchange", end);
      clearTimeout(t);
      done();
    };
    const t = setTimeout(end, ms);
    window.addEventListener("hashchange", end);
  });

// ---------- IPTV resume ----------
// A journey's IPTV step is often just {id, kind}: no progress. The film's own IPTV answer (as IptvDetails reads it) has it, so
// the pages warm it in the background for the word on the button (Play / Resume). A play asks again and waits for the answer: the
// player saves over the film's place, so it never starts one from 0:00 on a guess (lib/filmPlace).
const iptvResume = new Map<string, number>();
// Dropped on a session change and whenever playback saved progress ("jellytip-watched"): a film watched further must not
// restart from the old point
/** Library steps with a Jellyfin resume point (false = asked, none or not answered yet). */
const libResume = new Map<string, boolean>();
// What the Play buttons read: bumped when a resume answer lands or the maps are dropped
let version = 0;
/** Bumped when the maps are dropped: an answer asked before that is another person's, or older than what just played. */
let resetGen = 0;
const listeners = new Set<() => void>();
const bump = () => {
  version++;
  for (const l of [...listeners]) l();
};
if (typeof window !== "undefined")
  for (const ev of ["jellytip-session", "jellytip-watched"])
    window.addEventListener(ev, () => {
      resetGen++;
      iptvResume.clear();
      libResume.clear();
      bump();
    });
export function warmIptvResume(steps: JvStep[], first = 0): void {
  if (!uid()) return;
  const gen = resetGen;
  // Capped at 8, the offered step and the ones after it first
  const from = Math.max(0, first);
  const ids = [...steps.slice(from), ...steps.slice(0, from)].flatMap((x) => (x.source === "iptv" && x.iptv?.kind === "movie" && !x.iptv.resume && !iptvResume.has(x.iptv.id) ? [x.iptv.id] : []));
  for (const id of [...new Set(ids)].slice(0, 8)) {
    iptvResume.set(id, 0);
    void vodItem(id)
      .then((a) => {
        if (gen !== resetGen) return;
        if (a.status !== 200 || !a.data) return void iptvResume.delete(id); // a failed answer is not "from the start": ask again next time
        const p = a.data.progress;
        iptvResume.set(id, p && !p.played && p.position > 30 ? Math.floor(p.position) : 0);
        bump();
      })
      .catch(() => gen === resetGen && iptvResume.delete(id)); // ask again next time
  }
  const lib = [...new Set(steps.flatMap((x) => (x.source === "library" && x.itemId && !libResume.has(x.itemId) ? [x.itemId] : [])))];
  if (!lib.length) return;
  for (const id of lib) libResume.set(id, false);
  // In batches (as ServerRow): a long list journey must not build a URL the proxy refuses
  for (let i = 0; i < lib.length; i += 100) {
    const batch = lib.slice(i, i + 100);
    void getItems({ Ids: batch.join(",") })
      .then((r) => {
        if (gen !== resetGen) return;
        // A played film starts from the beginning (as the player reads it), whatever position is left on it
        for (const it of r.Items) libResume.set(it.Id.replace(/-/g, "").toLowerCase(), !it.UserData?.Played && (it.UserData?.PlaybackPositionTicks ?? 0) > 0);
        bump();
      })
      .catch(() => gen === resetGen && batch.forEach((id) => libResume.delete(id))); // ask again next time
  }
}

const partWatched = (st: JvStep): boolean =>
  st.source === "library" ? !!st.itemId && !!libResume.get(st.itemId) : st.iptv?.kind === "movie" && !!(st.iptv.resume || iptvResume.get(st.iptv.id));

/** Warms the resume points of `steps` and says, per step, whether Play would resume it. A series step opens its page: no. */
export function useResumable(steps: JvStep[], first = 0): (st: JvStep | null) => boolean {
  useSyncExternalStore(
    (cb) => {
      listeners.add(cb);
      return () => void listeners.delete(cb);
    },
    () => version,
  );
  // Asked again when the steps change or the maps were dropped, never because an answer landed (that would walk past the cap)
  const gen = resetGen;
  useEffect(() => warmIptvResume(steps, first), [steps, first, gen]);
  return (st) => !!st && partWatched(st);
}

/** The toast shows over the player: the web player's own note, or the phone's native IPTV player (it covers the page). */
function toastOverPlayer(text: string, nativeIptv: boolean) {
  if (nativeIptv) {
    const tryNotice = (left: number) =>
      void NativePlayer.notice({ text })
        .then((r) => !r.shown && left > 0 && window.setTimeout(() => tryNotice(left - 1), 1500))
        .catch(() => undefined);
    window.setTimeout(() => tryNotice(2), 1200);
  } else window.setTimeout(() => flashNote(text), 600); // after the player has mounted its note
}

/** Opens the player for step `index`, then (not blocking) start + play. False when the step can't play. */
async function playNow(j: JvJourney, index: number): Promise<boolean> {
  const st = j.steps[index];
  let path = st && isPlayable(st.source) ? stepPlayPath(st) : null;
  if (!st || !path) return false;
  if (st.source === "iptv" && st.iptv?.kind === "series") {
    go(path); // its page: nothing is playing yet, so no start / play
    return true;
  }
  const id = j.summary.id;
  // Asked at the press: a Remove / Add back / Drop still unanswered is waited for (playback never is)
  const settled = statusForPlay(id, j.summary.status);
  const user = uid();
  if (st.source === "iptv" && st.iptv) {
    const here = stillHere();
    path = await filmPath(st.iptv.id, st.title, vodItem);
    if (!here()) return true;
    if (path === vodPath(st.iptv.id)) {
      go(path); // the place could not be read: its page, and nothing is playing, so no start / play
      flashNote(PLACE_NOTE);
      return true;
    }
  }
  go(path);
  const native = nativeIptvPlayer && st.source === "iptv" && st.iptv?.kind !== "series";
  void (async () => {
    const status = await settled;
    if (uid() !== user) return; // switched person meanwhile
    const starts = status !== "active" && status !== "done"; // never a start on a finished journey
    // "Added" is said once the start has saved (or that it didn't); playback never waits for it
    if (starts) await sayWhenSaved(journeyAction(id, "start", status), TOAST_ADDED, (t) => toastOverPlayer(t, native));
    await journeyEvent(id, "play", st.tmdbId);
  })().catch(() => undefined);
  return true;
}

/** Plays step `index` of a loaded journey. False when it can't play or another play is under way. */
export function playStep(j: JvJourney, index: number): boolean {
  const st = j.steps[index];
  if (!st || !isPlayable(st.source) || !stepPlayPath(st)) return false;
  return gate.run(async () => {
    if (await playNow(j, index)) return routeChangeOr(HOLD_MS);
  });
}

/**
 * Home / the list hero: tonight's step of a journey. A fresh memo plays at once; otherwise a short fetch (3 s) for where it has
 * moved to, falling back to what the memo had; with neither (or no step to play), the path page opens, which has its own Retry. Own gate.
 */
/** [shown]: the key of the film on the button. That one plays, unless it has been seen meanwhile. */
export function playTonight(id: string, shown?: string | null): void {
  tonightGate.run(async () => {
    let j = freshJourney(id);
    if (!j) {
      const from = location.hash;
      const r = await fetchJourney(id, TONIGHT_WAIT_MS);
      if (location.hash !== from) return; // they went somewhere else meanwhile: a late answer must not pull them into a film
      if (r.kind === "missing") return go(journeyPath(id));
      j = r.kind === "ok" ? r.value : peekJourney(id)?.value ?? null;
    }
    if (!j) return go(journeyPath(id)); // as the TV (Slide:134-135): the path page has its own Retry; no flash note over Home
    const at = shown ? j.steps.findIndex((s, i) => !s.seen && isPlayable(s.source) && stepStableKey(s, i) === shown) : -1;
    const now = at >= 0 ? at : offeredIndex(j);
    if (now == null) return go(journeyPath(id));
    const found = j;
    // the step gate too, so a Play tap on the path page right after this one can't send a second start
    gate.run(async () => ((await playNow(found, now)) ? routeChangeOr(HOLD_MS) : go(journeyPath(id))));
  });
}
