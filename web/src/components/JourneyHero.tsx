// Journeys v1 pieces shared by #/journeys and the Home hero slide: the hero (tonight's step of a journey: backdrop, "YOUR JOURNEY:
// <title> · step n of m" once started, ▶ Play: <film> and See the path), the path strip, and a journey card for the rows.
import { Backdrop } from "./Backdrop";
import { imageUrl } from "../api/jellyfin";
import { heroView, heroWidth, tmdbHero } from "../lib/heroSize";
import { go } from "../lib/router";
import {
  askLabel, askText, btnLabel, canAsk, dot, getButtonLabel, journeyPath, kicker, meta, pathWindow, progress, progressLabel, yourJourneyLine, type JvAsk, type JvJourney, type JvStep, type JvSummary,
} from "../lib/journeysV1";
import { useMemo } from "react";
import { offeredIndex, offeredStep } from "../api/journeysV1";
import { seenLast, stepStableKey } from "../lib/journeyOrder";
import { playTonight, useResumable } from "../screens/journeyPlay";
import { askKey } from "../screens/useAsks";
import "../screens/Journeys.css";

/** The step's own art: TMDB's, the library's, the IPTV copy's; never another film's. Without a step the journey's. Null = the gradient. */
export function heroArt(s: JvSummary, step: JvStep | null): string | null {
  if (!step) return s.backdrop;
  return (
    step.backdrop ??
    (step.source === "library" && step.itemId ? imageUrl(step.itemId, "Backdrop", { maxWidth: 1920 }) : null) ??
    step.iptv?.backdrop ??
    null
  );
}

/** Admin "Get it" on the hub hero: the next gettable step, and how asking for it has gone. */
export interface HeroGet {
  index: number;
  title: string;
  ask: JvAsk | undefined;
  onGet: () => void;
}

export function JourneyHero({ s, j, get, failed, defaultPlay }: { /** The Journeys hub: Play is where the first key press lands. */ defaultPlay?: boolean; s: JvSummary; j: JvJourney | null; get?: HeroGet | null; failed?: { onRetry: () => void; retrying: boolean } | null }) {
  const steps = j?.steps ?? null;
  // (until the steps are here the film is not known: no name rather than another one than Play starts)
  const now = j ? offeredIndex(j) : s.nowIndex;
  const step = steps && now != null ? steps[now] : null;
  const total = steps ? steps.length : s.total;
  const status = j?.summary.status ?? s.status;
  const film = step?.title ?? null;
  const done = steps ? steps.filter((x) => x.seen).length : s.done;
  const art = step || failed || now == null ? heroArt(s, step) : null;
  const line =
    yourJourneyLine(s.title, status, now, done, total) ?? (status === "done" || now == null ? `${s.title} · every step seen` : kicker(s.title, done, total));
  const facts = step ? [step.year, meta(step)].filter(Boolean).join(" · ") : null;
  const resumes = useResumable(useMemo(() => (step ? [step] : []), [step]));
  return (
    <div className="hero jv-hero" data-journey={s.id}>
      {art ? <Backdrop url={tmdbHero(art, heroWidth(heroView()))} fallback={art} clearOnFail focal={null} kenBurns /> : <div className="jv-hero-fallback" aria-hidden />}
      <div className="hero-click" onClick={() => go(journeyPath(s.id))} aria-hidden />
      <div className="scrim-left" />
      <div className="scrim-bottom" />
      <div className="hero-text">
        <div className="hero-kicker jv-kicker">
          {line}
          {s.curated && <span className="jv-pill">Curated</span>}
        </div>
        <h1 className="title-text big">{film ?? s.title}</h1>
        {facts && <div className="line">{facts}</div>}
        {/* a curated step has a "why"; a quest has none, so the journey's premise says what the path is (TV V1Page:496) */}
        {step && (step.why ?? j?.premise) && <p className="overview two">{step.why ?? j?.premise}</p>}
        {failed && (
          <p className="line jv-hero-failed" role="alert">
            Couldn't load tonight's step.
          </p>
        )}
        <div className="buttons">
          {failed && (
            <button className="btn primary jv-btn" data-nav data-autofocus aria-disabled={failed.retrying} onClick={() => !failed.retrying && failed.onRetry()}>
              {failed.retrying ? "Retrying…" : "Retry"}
            </button>
          )}
          {!failed && now != null && (
            <button className="btn primary jv-btn" data-nav data-fkey="jv-hero-play" data-autofocus={defaultPlay || undefined} onClick={() => playTonight(s.id, step && now != null ? stepStableKey(step, now) : null)}>
              {film ? btnLabel("play", film, resumes(step)) : "▶ Play"}
            </button>
          )}
          <button className="btn jv-btn" data-nav onClick={() => go(journeyPath(s.id))}>
            See the path
          </button>
          {!failed && get && (
            <button className={`btn jv-btn jv-get${get.ask ? ` st-${get.ask.state}` : ""}`} data-nav disabled={!canAsk(get.ask)} onClick={get.onGet}>
              {getButtonLabel(get.title, get.ask)}
            </button>
          )}
        </div>
        {get?.ask && get.ask.state !== "asking" && <p className={`jv-ask st-${get.ask.state}`}>{askText(get.ask)}</p>}
      </div>
    </div>
  );
}

const DOT_MARK = { done: "✓", now: "●", next: "○", gap: "○", skipped: "↷" } as const;
const DOT_WORD = { done: "Seen", now: "Tonight", next: "Next", gap: "Not here yet", skipped: "Skipped" } as const;

/** The path under the hero: up to 5 steps around tonight's ("+n" either side), in a row that scrolls sideways on a phone. */
export function PathStrip({ j, onGet, asks }: { j: JvJourney; onGet?: (i: number) => void; asks?: Record<string, JvAsk> }) {
  const now = offeredIndex(j);
  // Seen films at the back, as on the journey's page; shown[p] is the step's own index, which Get / asks / dots keep using
  const shown = seenLast(j.steps);
  const w = pathWindow(shown.length, now == null ? null : shown.indexOf(now));
  if (w.to < 0) return null;
  const open = () => go(journeyPath(j.summary.id));
  return (
    <section className="row jv-strip" aria-label="The path" data-row-id="jv:path">
      <h2 className="row-title">The path: {j.summary.title}</h2>
      <div className="row-scroll">
        {w.before > 0 && (
          <button className="jv-step-chip more" data-nav onClick={open} aria-label={`${w.before} earlier steps`}>
            +{w.before}
          </button>
        )}
        {shown.slice(w.from, w.to + 1).map((i, k) => {
          const st = j.steps[i];
          const place = w.from + k + 1;
          const d = dot(j.steps, i, now);
          const word = d === "gap" && st.source === "missing" ? "Not available" : DOT_WORD[d];
          if (onGet && st.source === "gettable") {
            // admin: a gettable step on the strip is a "Get it" chip (or how the ask went), as on the TV (V1Page:544-549)
            const a = asks?.[askKey(st, i)];
            return (
              <button key={`${st.n}:${st.tmdbId ?? st.title}`} className={`jv-step-chip gap jv-get-chip${a ? ` st-${a.state}` : ""}`} data-nav disabled={!canAsk(a)} onClick={() => onGet(i)} aria-label={`Step ${place}: ${st.title}. ${getButtonLabel("it", a)}`}>
                <span className="jv-dot" aria-hidden>
                  ○
                </span>
                <span className="jv-chip-text">
                  <span className="jv-chip-n">{place}</span> {st.title}
                </span>
                <span className="jv-chip-state">{askLabel(a)}</span>
              </button>
            );
          }
          return (
            <button key={`${st.n}:${st.tmdbId ?? st.title}`} className={`jv-step-chip ${d}`} data-nav onClick={open} aria-label={`Step ${place}: ${st.title}, ${word}`}>
              <span className="jv-dot" aria-hidden>
                {DOT_MARK[d]}
              </span>
              <span className="jv-chip-text">
                <span className="jv-chip-n">{place}</span> {st.title}
              </span>
              <span className="jv-chip-state">{word}</span>
            </button>
          );
        })}
        {w.after > 0 && (
          <button className="jv-step-chip more" data-nav onClick={open} aria-label={`${w.after} more steps`}>
            +{w.after}
          </button>
        )}
      </div>
    </section>
  );
}

/** A journey in a row: its poster (or a titled gradient), title, a progress bar and tonight's film. */
export function JourneyCard({ s }: { s: JvSummary }) {
  // (steps not here yet: an active journey shows its name, not the first film's poster, which is not the one offered)
  const step = offeredStep(s.id);
  const film = step?.title;
  const poster = step ? step.poster : step === undefined && s.status === "active" && s.nowIndex != null ? null : s.poster;
  const next = s.status === "done" || s.nowTitle == null ? "Every step seen" : film ? `Next: ${film}` : null;
  return (
    <button className="jv-card" data-nav data-jid={s.id} onClick={() => go(journeyPath(s.id))} aria-label={`${s.title}, ${progressLabel(s)} seen.${next ? ` ${next}` : ""}`}>
      <span className="jv-card-art">
        {poster ? <img src={poster} alt="" loading="lazy" draggable={false} /> : <span className="jv-card-fallback">{s.title}</span>}
        {s.curated && <span className="jv-pill on-art">Curated</span>}
      </span>
      <span className="jv-card-title">{s.title}</span>
      <span className="jv-bar" aria-hidden>
        <span style={{ width: `${Math.round(progress(s) * 100)}%` }} />
      </span>
      <span className="jv-card-sub">
        {progressLabel(s)} seen{next ? ` · ${next}` : ""}
      </span>
    </button>
  );
}
