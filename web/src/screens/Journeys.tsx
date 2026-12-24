// #/journeys (Journeys v1, server-built, per person; kids filtering is the server's): the hero is tonight's step of the active
// journey, else the top of Yours, Start or Finish (a journey that is gone, 404, hands over to the next, up to 3, as on the TV);
// the path strip under it; then the rows Yours / Start something new / Finish what you started, in the TV's and the mock's order.
// Back paints the session memo (api/journeysV1.ts) with no request and no re-rank; the router puts scroll and row offsets back.
import { useEffect, useRef, useState } from "react";
import { LoadError } from "../components/LoadError";
import { failureMessage } from "../lib/loadError";
import { fetchJourney, freshJourney, peekJourney, useJourney, useJourneysHome } from "../api/journeysV1";
import { stepsToLoad } from "../lib/journeyPick";
import { getIndex, heroCandidates, isHomeEmpty, pickHero, rowOf, seedGone, shownHero } from "../lib/journeysV1";
import { JourneyCard, JourneyHero, PathStrip } from "../components/JourneyHero";
import { askKey, useAsks } from "./useAsks";
import "./Journeys.css";

const ROWS: { key: "yours" | "start" | "finish"; title: string }[] = [
  { key: "yours", title: "Your journeys" },
  { key: "start", title: "Start something new" },
  { key: "finish", title: "Finish what you started" },
];

/** His own journeys whose steps the page loads by itself. */
const YOURS_LOADED = 8;

export function Journeys() {
  const L = useJourneysHome();
  const home = L.value;
  // The hero: the first of the first HERO_TRIES candidates that is not gone. A 404 for one (hidden / gone since the list) moves on
  // to the next; a failure does not (that is the hero's Retry, and the same journey keeps retrying with backoff)
  // Candidates whose memo already says 404 are skipped from the first paint (no hero-less frame, no height jump for scroll
  // restore) and asked again in the background for the next visit; a candidate that comes back ok does not flip the hero mid-view.
  const [gone, setGone] = useState<string[]>([]);
  const cands = home ? heroCandidates(home) : [];
  const seed = useRef<string[] | null>(null);
  if (home && seed.current === null) seed.current = seedGone(cands, (c) => !!peekJourney(c)?.gone);
  const heroId = pickHero(cands, [...gone, ...(seed.current ?? [])]);
  useEffect(() => {
    // Re-ask seeded gone candidates once per visit, only while the tab is visible (no requests from a hidden tab).
    const ids = seed.current ?? [];
    if (!ids.length) return;
    const go = () => {
      if (document.hidden) return;
      document.removeEventListener("visibilitychange", go);
      for (const c of ids) void fetchJourney(c).catch(() => undefined);
    };
    if (document.hidden) document.addEventListener("visibilitychange", go);
    else go();
    return () => document.removeEventListener("visibilitychange", go);
  }, [!!home]); // eslint-disable-line react-hooks/exhaustive-deps
  // The steps of his own journeys, one after the other, so their cards show the film each offers (and its poster)
  const yours = home?.yours.slice(0, YOURS_LOADED).join("|") ?? "";
  useEffect(() => {
    let alive = true;
    let busy = false;
    const load = async () => {
      if (busy) return;
      busy = true;
      for (const id of stepsToLoad(yours ? yours.split("|") : [], heroId, (x) => !!freshJourney(x))) {
        if (!alive || document.hidden) break;
        await fetchJourney(id).catch(() => undefined);
      }
      busy = false;
    };
    // Again when the tab comes back: what failed, was cut off or is old by then
    const back = () => void (!document.hidden && load());
    document.addEventListener("visibilitychange", back);
    void load();
    return () => {
      alive = false;
      document.removeEventListener("visibilitychange", back);
    };
  }, [yours, heroId]);
  const hj = useJourney(heroId);
  useEffect(() => {
    if (heroId && hj.missing) setGone((g) => (g.includes(heroId) ? g : [...g, heroId]));
  }, [heroId, hj.missing]);
  const hjv = hj.value && heroId && hj.value.summary.id === heroId ? hj.value : null;
  const { asks, ask } = useAsks(heroId ?? "", hjv?.steps ?? []);
  if (!home) {
    return (
      <div className="journeys jv-page">
        <h1 className="page-title">Journeys</h1>
        {L.missing ? (
          <>
            <p className="empty">Journeys aren't available.</p>
            <RetryButton L={L} />
          </>
        ) : L.failures > 0 ? (
          <LoadError title="Couldn't load your journeys" message={failureMessage(L.status)} onRetry={L.retryNow} />
        ) : (
          <p className="empty">Loading…</p>
        )}
      </div>
    );
  }
  if (isHomeEmpty(home))
    return (
      <div className="journeys jv-page">
        <h1 className="page-title">Journeys</h1>
        <p className="empty">No journeys yet. They're built overnight from your lists and films.</p>
        <RetryButton L={L} />
      </div>
    );
  // Hero always first: never an empty frame while a gone one hands over, and a plain one when every candidate is gone
  const showId = shownHero(cands, [...gone, ...(seed.current ?? [])], hj.missing);
  const heroS = showId ? home.journeys[showId] : null;
  const j = hjv;
  const gi = j ? getIndex(j.steps) : null;
  const get = j && gi != null ? { index: gi, title: j.steps[gi].title, ask: asks[askKey(j.steps[gi], gi)], onGet: () => ask(gi) } : null;
  const failed = !j && !hj.missing && hj.failures > 0 ? { onRetry: hj.retryNow, retrying: hj.retrying } : null;
  return (
    <div className="jv-home">
      {heroS ? (
        <JourneyHero s={j?.summary ?? heroS} j={j} get={get} failed={failed} defaultPlay />
      ) : (
        <div className="hero jv-hero">
          <div className="jv-hero-fallback" aria-hidden />
          <div className="scrim-bottom" />
          <div className="hero-text">
            <h1 className="title-text big">Journeys</h1>
            <p className="overview">Pick a journey below.</p>
          </div>
        </div>
      )}
      <div className="rows jv-rows">
        {j && <PathStrip j={j} onGet={ask} asks={asks} />}
        {ROWS.map((r) => {
          const cards = rowOf(home, home[r.key]);
          if (!cards.length) return null;
          return (
            <section key={r.key} className="row jv-row" data-row-id={`jv:${r.key}`}>
              <h2 className="row-title">{r.title}</h2>
              <div className="row-scroll">
                {cards.map((s) => (
                  <JourneyCard key={s.id} s={s} />
                ))}
              </div>
            </section>
          );
        })}
      </div>
    </div>
  );
}

/** Retry on an empty / unavailable hub: asks again even though the (empty) answer is fresh. */
function RetryButton({ L }: { L: { retryNow: () => void; retrying: boolean } }) {
  return (
    <button className="btn jv-btn jv-empty-retry" data-nav data-autofocus aria-disabled={L.retrying} onClick={() => !L.retrying && L.retryNow()}>
      {L.retrying ? "Retrying…" : "Retry"}
    </button>
  );
}
