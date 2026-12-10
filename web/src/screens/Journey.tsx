// #/journeys/<id>, "See the path" (Journeys v1): the premise, every step in order with seen ticks, skipped marks, facts and the
// curated "why". Play is the way in (it starts the journey; no Start button). Started: Remove (server pause, progress kept) or
// Add back; Drop only behind a confirm with Keep it focused. Get it on any gettable step (the server marks those for admins
// only), with its own Asking… / On its way / Blocked: <reason>. A missing step says why and has no action.
import { LoadError } from "../components/LoadError";
import { failureMessage } from "../lib/loadError";
import { useEffect, useRef, useState } from "react";
import { journeyAction, journeyEvent, useJourney } from "../api/journeysV1";
import { flashNote } from "../components/TasteButtons";
import { Backdrop } from "../components/Backdrop";
import { heroArt } from "../components/JourneyHero";
import { back, go, isRestoring } from "../lib/router";
import { focusFirst } from "../lib/spatial";
import {
  askLabel, askText, btnLabel, canAsk, dot, facts, getButtonLabel, getIndex, kicker, missingReason, nowIndex, pathButtons, pathInfo, sourceBadge, stepAction, stepDetailsPath, TOAST_ADDED,
  sayWhenSaved, TOAST_DROPPED, TOAST_REMOVED, yourJourneyLine, type JvBtn, type JvJourney, type JvStep,
} from "../lib/journeysV1";
import { playStep, useResumable } from "./journeyPlay";
import { playWord } from "../lib/playLabel";
import { askKey, useAsks } from "./useAsks";
import "./Journeys.css";

const KIND = { curated: "Curated journey", list: "From a list", director: "A director's films", franchise: "A series in order" } as Record<string, string>;
const STATE = { done: "✓ Seen", now: "Tonight", skipped: "Skipped", gap: "", next: "" } as const;

export function Journey({ id }: { id: string }) {
  const L = useJourney(id);
  const j = L.value && L.value.summary.id === id ? L.value : null;
  // A page with a default button takes the focus on load (not on Back, which restores its own; focusFirst skips touch)
  const err = j ? null : L.missing ? "missing" : L.failures > 0 ? "failed" : null;
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (err && !isRestoring()) focusFirst(box.current ?? undefined);
  }, [err, id]);
  if (!j) {
    return (
      <div className="journeys jv-page" ref={box}>
        {L.missing ? (
          <LoadError title="This journey isn't available." message="It may have been removed or changed." onBack={() => back("/journeys")} />
        ) : L.failures > 0 ? (
          <LoadError title="Couldn't load this journey" message={failureMessage(L.status)} onRetry={L.retryNow} onBack={() => back()} />
        ) : (
          <p className="empty">Loading…</p>
        )}
      </div>
    );
  }
  return <Path key={j.summary.id} j={j} />;
}

function Path({ j }: { j: JvJourney }) {
  const id = j.summary.id;
  const s = j.summary;
  const now = nowIndex(j.steps);
  const nowStep = now != null ? j.steps[now] : null;
  const [confirming, setConfirming] = useState(false);
  const { asks, ask } = useAsks(id, j.steps);
  const btnBox = useRef<HTMLDivElement>(null);
  // The button a press swaps in takes the focus (Remove -> Add back, Drop -> Keep it, Keep it -> Drop, Yes -> Add back), so a
  // keyboard / remote user is never left on nothing
  const [focusBtn, setFocusBtn] = useState<JvBtn | null>(null);
  useEffect(() => {
    if (!focusBtn) return;
    btnBox.current?.querySelector<HTMLElement>(`[data-btn="${focusBtn}"]`)?.focus({ preventScroll: true });
    setFocusBtn(null);
  }, [focusBtn, s.status, confirming]);
  const resumes = useResumable(j.steps);
  useEffect(() => {
    if (!isRestoring() && document.activeElement === document.body && btnBox.current) focusFirst(btnBox.current);
  }, []);
  // Skip takes its own button away: the focus goes to the new tonight's step (or the header when nothing is left)
  const [skipped, setSkipped] = useState(false);
  useEffect(() => {
    if (!skipped) return;
    setSkipped(false);
    const at = document.activeElement;
    // not on touch: no focus ring to keep, and the scroll would move the page under the thumb (as focusFirst)
    if (matchMedia("(hover: none) and (pointer: coarse)").matches) return;
    if (at !== document.body && !at?.closest(".jv-steps")) return;
    const next = document.querySelector<HTMLElement>(".jv-step.now [data-play]") ?? btnBox.current?.querySelector<HTMLElement>("[data-nav]");
    next?.focus({ preventScroll: true });
    next?.scrollIntoView({ block: "nearest" });
  }, [skipped, now]);
  // One status write at a time: a second press while the first is unanswered would roll back to a status that never saved
  const writing = useRef(false);
  const [saving, setSaving] = useState(false);
  /** The toast waits for the answer; a failure puts the buttons back, and the focus with them. */
  const write = (what: "start" | "pause" | "drop", ok: string, from: JvBtn) => {
    writing.current = true;
    setSaving(true);
    void sayWhenSaved(journeyAction(id, what, s.status), ok, flashNote).then((saved) => {
      writing.current = false;
      setSaving(false);
      const at = document.activeElement;
      if (!saved && (at === document.body || btnBox.current?.contains(at))) setFocusBtn(from);
    });
  };

  const buttons = pathButtons(s.status, nowStep != null, confirming);
  const press = (b: JvBtn) => {
    if (writing.current && b !== "play" && b !== "dropCancel") return;
    switch (b) {
      case "play":
        if (now != null) playStep(j, now);
        return;
      case "remove":
        write("pause", TOAST_REMOVED, "remove");
        setFocusBtn("addBack");
        return;
      case "addBack":
        write("start", TOAST_ADDED, "addBack");
        setFocusBtn("remove");
        return;
      case "drop":
        setConfirming(true);
        setFocusBtn("dropCancel");
        return;
      case "dropConfirm":
        write("drop", TOAST_DROPPED, "drop");
        setConfirming(false);
        setFocusBtn("addBack");
        return;
      case "dropCancel":
        setConfirming(false);
        setFocusBtn("drop");
        return;
    }
  };

  const skip = (st: JvStep) => {
    if (!st.tmdbId) return;
    void sayWhenSaved(journeyEvent(id, "skip", st.tmdbId), `Skipped ${st.title}`, flashNote);
    setSkipped(true);
  };

  const line = yourJourneyLine(s.title, s.status, now, j.steps.length) ?? (now != null ? kicker(KIND[s.kind] ?? "Journey", now, j.steps.length) : "Every step seen");
  const info = pathInfo(s, j.steps.length, j.maxRating);
  const getAt = getIndex(j.steps);
  const getA = getAt != null ? asks[askKey(j.steps[getAt], getAt)] : undefined;
  const art = heroArt(s, nowStep);
  return (
    <div className="jv-path">
      <div className="jv-path-head">
        {art ? <Backdrop url={art} focal={null} /> : <div className="jv-hero-fallback" aria-hidden />}
        <div className="scrim-left" />
        <div className="scrim-bottom" />
        <div className="jv-path-text">
          <div className="hero-kicker jv-kicker">
            {line}
            {s.curated && <span className="jv-pill">Curated</span>}
          </div>
          <h1 className="title-text big">{s.title}</h1>
          {j.premise && <p className="overview">{j.premise}</p>}
          <div className="line dim">{info}</div>
          {confirming && <p className="line">Drop this journey? It leaves your rows; you can still open it from here.</p>}
          <div className="buttons jv-buttons" ref={btnBox}>
            {buttons.map((b) => (
              <button
                key={b}
                data-btn={b}
                data-fkey={b === "play" ? "jv-play" : undefined}
                className={`btn jv-btn${b === "play" || b === "dropCancel" ? " primary" : ""}${b === "drop" ? " ghost" : ""}`}
                data-nav
                aria-disabled={saving && b !== "play" && b !== "dropCancel" ? true : undefined}
                {...(b === "play" ? { "data-autofocus": "" } : {})}
                onClick={() => press(b)}
              >
                {btnLabel(b, nowStep?.title ?? null, resumes(nowStep))}
              </button>
            ))}
            {!confirming && getAt != null && (
              <button className={`btn jv-btn jv-get${getA ? ` st-${getA.state}` : ""}`} data-btn="get" data-nav disabled={!canAsk(getA)} onClick={() => ask(getAt)}>
                {getButtonLabel(j.steps[getAt].title, getA)}
              </button>
            )}
          </div>
          {getA && getA.state !== "asking" && <p className={`jv-ask st-${getA.state}`}>{askText(getA)}</p>}
        </div>
      </div>
      <ol className="jv-steps">
        {j.steps.map((st, i) => {
          const d = dot(j.steps, i, now);
          const act = stepAction(st);
          const key = askKey(st, i);
          const a = asks[key];
          const details = stepDetailsPath(st);
          const reason = missingReason(st);
          return (
            <li key={key} className={`jv-step ${d}`} data-fid={`jv:${i}`}>
              <button className="jv-step-art" data-nav={details ? "" : undefined} tabIndex={details ? 0 : -1} disabled={!details} onClick={() => details && go(details)} aria-label={details ? `${st.title}: details` : st.title}>
                {st.poster ? <img src={st.poster} alt="" loading="lazy" draggable={false} /> : <span className="jv-step-noart">{st.title}</span>}
                <span className="jv-step-n" aria-hidden>
                  {i + 1}
                </span>
              </button>
              <div className="jv-step-body">
                <div className="jv-step-top">
                  <span className="jv-step-title">
                    {st.title}
                    {st.year ? <span className="jv-year"> ({st.year})</span> : null}
                  </span>
                  {STATE[d] && <span className={`jv-mark ${d}`}>{STATE[d]}</span>}
                </div>
                <div className="jv-step-meta">
                  {facts(st)}
                  <span className={`jv-src src-${st.source}`}>{sourceBadge(st.source)}</span>
                  {st.rewatch && <span className="jv-src">Rewatch</span>}
                </div>
                {st.why && <p className="jv-why">{st.why}</p>}
                <div className="jv-step-actions">
                  {act === "play" && (
                    <button className={`btn jv-btn${i === now ? " primary" : ""}`} data-nav data-play data-fkey={`jv-play:${i}`} onClick={() => playStep(j, i)}>
                      ▶ {playWord(resumes(st))}
                    </button>
                  )}
                  {act === "play" && details && (
                    <button className="btn jv-btn" data-nav onClick={() => go(details)}>
                      Details
                    </button>
                  )}
                  {i === now && !st.seen && !!st.tmdbId && (
                    <button className="btn jv-btn ghost" data-nav onClick={() => skip(st)}>
                      Skip this one
                    </button>
                  )}
                  {act === "get" && (
                    <button className={`btn jv-btn jv-get${a ? ` st-${a.state}` : ""}`} data-nav disabled={!canAsk(a)} onClick={() => ask(i)}>
                      {askLabel(a)}
                    </button>
                  )}
                  {act === "get" && a && a.state !== "asking" && <span className={`jv-ask st-${a.state}`}>{askText(a)}</span>}
                  {act === "get" && !a && <span className="jv-ask">Not here yet</span>}
                  {reason && <span className="jv-ask">{reason}</span>}
                </div>
              </div>
            </li>
          );
        })}
      </ol>
    </div>
  );
}
