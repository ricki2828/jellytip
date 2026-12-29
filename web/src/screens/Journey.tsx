// #/journeys/<id> — System 2030 Journeys Monograph:
// one journey as a choice of films ("Pick any unseen film", as on the TV): the chosen film large, then the ones ready to watch, the
// watched ones and the ones not in the library. The words and groups are in lib/journeyOrder.
import { LoadError } from "../components/LoadError";
import { failureMessage } from "../lib/loadError";
import { useEffect, useMemo, useRef, useState } from "react";
import { journeyAction, journeyEvent, offeredIndex, useJourney } from "../api/journeysV1";
import { uid } from "../api/jellyfin";
import { flashNote } from "../components/TasteButtons";
import { Backdrop } from "../components/Backdrop";
import { CinemaSheet, CinemaSheetGroup } from "../components/CinemaSheet";
import { heroArt, openStep, stepAsked } from "../components/JourneyHero";
import { back, go, isRestoring } from "../lib/router";
import { focusFirst } from "../lib/spatial";
import {
  btnLabel, facts, pathButtons, runtime, stepAction, stepDetailsPath, TOAST_ADDED,
  sayWhenSaved, TOAST_DROPPED, TOAST_REMOVED, isPlayable, type JvBtn, type JvJourney, type JvStep,
} from "../lib/journeysV1";
import { canMoveReady, choiceLine, groupCounts, journeyGroups, moveKey, nothingReady, orderAfterMove, orderNote, READY_LEAD, readJourneyOrder, readyLine, writeJourneyOrder, type IndexedStep } from "../lib/journeyOrder";
import { playStep, useResumable } from "./journeyPlay";
import { playWord } from "../lib/playLabel";
import "./Journeys.css";

const KIND = { curated: "Curated journey", list: "From a list", director: "A director's films", franchise: "A series in order" } as Record<string, string>;

export function Journey({ id }: { id: string }) {
  const L = useJourney(id);
  const j = L.value && L.value.summary.id === id ? L.value : null;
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
  return <Monograph key={j.summary.id} j={j} />;
}

function Monograph({ j }: { j: JvJourney }) {
  const id = j.summary.id;
  const s = j.summary;
  const userId = uid() ?? "anon";
  const [customOrder, setCustomOrder] = useState<string[] | null>(() => readJourneyOrder(userId, id));
  const g = useMemo(() => journeyGroups(j.steps, customOrder), [j.steps, customOrder]);
  const { ready, watched, missing } = g;

  // The film this visit offers (the same one Home and Play use), else the first that is ready
  const nowOrig = offeredIndex(j);
  const [selectedKey, setSelectedKey] = useState<string | null>(null);
  const playableWatched = watched.filter((x) => isPlayable(x.step.source));
  const activeEntry =
    [...ready, ...playableWatched].find((x) => x.key === selectedKey) ?? ready.find((x) => x.origIndex === nowOrig) ?? ready[0] ?? null;
  const readyPos = activeEntry ? ready.indexOf(activeEntry) : -1;
  const activeStep = activeEntry?.step ?? null;
  const [sheetOpen, setSheetOpen] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const resumes = useResumable(j.steps, nowOrig ?? 0);

  const writing = useRef(false);
  const [saving, setSaving] = useState(false);
  const write = (what: "start" | "pause" | "drop", ok: string) => {
    if (writing.current) return;
    writing.current = true;
    setSaving(true);
    void sayWhenSaved(journeyAction(id, what, s.status), ok, flashNote).then(() => {
      writing.current = false;
      setSaving(false);
    });
  };

  const buttons = pathButtons(s.status, activeEntry != null, confirming);
  const pressStatus = (b: JvBtn) => {
    switch (b) {
      case "remove":
        write("pause", TOAST_REMOVED);
        setSheetOpen(false);
        return;
      case "addBack":
        write("start", TOAST_ADDED);
        setSheetOpen(false);
        return;
      case "drop":
        setConfirming(true);
        return;
      case "dropConfirm":
        write("drop", TOAST_DROPPED);
        setConfirming(false);
        setSheetOpen(false);
        return;
      case "dropCancel":
        setConfirming(false);
        return;
    }
  };

  const skip = (st: JvStep) => {
    if (!st.tmdbId) return;
    void sayWhenSaved(journeyEvent(id, "skip", st.tmdbId), `Skipped ${st.title}`, flashNote);
  };

  const reorder = (delta: -1 | 1) => {
    if (!activeEntry || !canMoveReady(ready, readyPos, delta)) return;
    const moved = moveKey(ready.map((x) => x.key), readyPos, delta);
    if (!moved) return;
    const next = orderAfterMove(j.steps, customOrder, moved);
    setSelectedKey(activeEntry.key); // the page stays on the film that moved
    setCustomOrder(next);
    writeJourneyOrder(userId, id, next);
    flashNote(delta < 0 ? `Moved ${activeEntry.step.title} earlier` : `Moved ${activeEntry.step.title} later`);
  };

  const resetOrder = () => {
    setCustomOrder(null);
    writeJourneyOrder(userId, id, null);
    flashNote("Restored original journey order");
  };

  const activeDetails = activeStep ? stepDetailsPath(activeStep) : null;
  const art = heroArt(s, activeStep);
  const info = [j.maxRating ? `Rated ${j.maxRating}` : null, groupCounts(g)].filter(Boolean).join(" · ");
  const pickLine = choiceLine(s.kind, g) ?? orderNote(s.kind, j.steps);
  const [emptyTitle, emptyText] = nothingReady(g);
  const film = (x: IndexedStep) => {
    const st = x.step;
    const chosen = x === activeEntry;
    const details = stepDetailsPath(st);
    // A watched film that is no longer here can be asked for again
    const ask = !isPlayable(st.source) && stepAction(st) === "details";
    return (
      <li key={x.key} className="jv-strip-li" data-fid={`jv:${x.origIndex}`}>
        <button
          type="button"
          data-nav
          className={`jv-strip-step${st.seen ? " done" : st.skipped ? " skipped" : ""}${chosen ? " active" : ""}`}
          aria-pressed={ask ? undefined : chosen}
          aria-label={ask ? `${st.title}: watched, ${stepAsked(st) ? "requested" : "request for library"}` : undefined}
          disabled={!ask && !isPlayable(st.source)}
          onClick={() => (ask ? openStep(st) : setSelectedKey(x.key))}
          onDoubleClick={() => details && go(details)}
        >
          <div className="jv-strip-thumb">
            {st.backdrop ?? st.poster ? <img src={(st.backdrop ?? st.poster)!} alt="" loading="lazy" draggable={false} /> : <span className="jv-strip-fallback">{st.title}</span>}
            {st.seen ? <span className="jv-strip-badge seen" aria-label="Watched">✓</span> : st.skipped && <span className="jv-strip-badge">Skipped</span>}
          </div>
          <div className="jv-strip-name">{st.title}</div>
          <div className="jv-strip-year tabular">{[st.year, runtime(st.runtimeMin)].filter(Boolean).join(" · ")}</div>
        </button>
      </li>
    );
  };

  return (
    <div className="jv-path jv-monograph-page">
      <div className="jv-mono-header">
        <div>
          <div className="jv-mono-eyebrow">
            <span>{KIND[s.kind] ?? "Journey"}</span>
            {s.curated && <span className="jv-pill">Curated</span>}
          </div>
          <h1 className="jv-mono-h1">{s.title}</h1>
          {j.premise && <p className="jv-mono-premise">{j.premise}</p>}
          {pickLine && <p className="jv-pick">{pickLine}</p>}
        </div>
        <div className="jv-mono-meta-right">
          <span className="jv-mono-count tabular">{info}</span>
          {customOrder && (
            <button className="btn small" type="button" onClick={resetOrder}>
              Reset order
            </button>
          )}
          <button className="btn icon-btn" type="button" aria-label="Journey options" title="Journey options" onClick={() => setSheetOpen(true)}>
            <svg viewBox="0 0 24 24" aria-hidden>
              <circle cx="6" cy="12" r="1.4" fill="currentColor" stroke="none" />
              <circle cx="12" cy="12" r="1.4" fill="currentColor" stroke="none" />
              <circle cx="18" cy="12" r="1.4" fill="currentColor" stroke="none" />
            </svg>
          </button>
        </div>
      </div>

      {/* 2.39:1 Cinema Monograph Stage */}
      <section className="jv-monograph">
        <div className="jv-mono-frame">
          {art ? <Backdrop url={art} clearOnFail focal={null} /> : <div className="jv-hero-fallback" aria-hidden />}
          <div className="jv-mono-scrim" aria-hidden />
          <div className="jv-mono-content">
            {activeStep?.seen && <span className="jv-chapter-tag">Watched</span>}
            <h2 className="jv-chapter-title">
              {activeStep ? (
                <>
                  {activeStep.title}
                  {activeStep.year ? <span className="jv-year"> ({activeStep.year})</span> : null}
                </>
              ) : (
                emptyTitle
              )}
            </h2>
            {activeStep && <div className="jv-chapter-facts tabular">{facts(activeStep)}</div>}
            {(!activeStep || activeStep.why) && <p className="jv-liner-note">{activeStep ? activeStep.why : emptyText}</p>}

            <div className="buttons action-cluster">
              {activeEntry && (
                <button
                  className="btn primary"
                  data-nav
                  data-autofocus
                  onClick={() => playStep(j, activeEntry.origIndex)}
                >
                  <svg className="btn-play-ic" viewBox="0 0 24 24" aria-hidden><path d="M6.5 4.8v14.4L19 12Z" /></svg>
                  {playWord(resumes(activeEntry.step))} {activeEntry.step.title}
                </button>
              )}
              {activeDetails && (
                <button className="btn" data-nav onClick={() => go(activeDetails)}>
                  Details
                </button>
              )}
              {readyPos >= 0 && ready.length > 1 && (
                <div className="jv-reorder-group" role="group" aria-label="Change film order">
                  <button
                    className="btn icon-btn"
                    type="button"
                    data-nav
                    disabled={!canMoveReady(ready, readyPos, -1)}
                    onClick={() => reorder(-1)}
                    aria-label="Move earlier in journey"
                    title="Move earlier"
                  >
                    <svg viewBox="0 0 24 24" aria-hidden><path d="M15 6l-6 6 6 6" /></svg>
                  </button>
                  <button
                    className="btn icon-btn"
                    type="button"
                    data-nav
                    disabled={!canMoveReady(ready, readyPos, 1)}
                    onClick={() => reorder(1)}
                    aria-label="Move later in journey"
                    title="Move later"
                  >
                    <svg viewBox="0 0 24 24" aria-hidden><path d="M9 6l6 6-6 6" /></svg>
                  </button>
                </div>
              )}
              {activeEntry && readyPos >= 0 && !activeEntry.step.skipped && !!activeEntry.step.tmdbId && (
                <button className="btn ghost" type="button" data-nav onClick={() => skip(activeEntry.step)}>
                  Skip
                </button>
              )}
            </div>
          </div>
        </div>

        {ready.length > 0 && (
          <div className="jv-group">
            <h2 className="jv-group-head">
              {READY_LEAD} <span className="tabular">{readyLine(ready)}</span>
            </h2>
            <ol className="jv-filmstrip" aria-label={READY_LEAD}>{ready.map(film)}</ol>
          </div>
        )}
        {watched.length > 0 && (
          <div className="jv-group">
            <h2 className="jv-group-head">
              Watched <span className="tabular">{watched.length}</span>
            </h2>
            <ol className="jv-filmstrip" aria-label="Watched">{watched.map(film)}</ol>
          </div>
        )}
      </section>

      {missing.length > 0 && (
        <section className="jv-group">
          <h2 className="jv-group-head">
            Not in library <span className="tabular">{missing.length}</span>
          </h2>
          <ul className="jv-unavail-list">
            {missing.map(({ key, step: st }) => (
              <li key={key} className="jv-unavail-row">
                <div className="jv-unavail-info">
                  <span className="jv-unavail-title">
                    {st.title}
                    {st.year ? <span className="jv-year"> ({st.year})</span> : null}
                  </span>
                  {st.why && <p className="jv-unavail-why">{st.why}</p>}
                </div>
                <div className="jv-unavail-act">
                  {stepAction(st) === "details" ? (
                    <button className="btn small" data-nav data-fkey={`jv-missing:${st.tmdbId}`} aria-label={`${st.title}: ${stepAsked(st) ? "requested" : "request for library"}`} onClick={() => openStep(st)}>
                      {stepAsked(st) ? "Requested" : "Request for library"}
                    </button>
                  ) : (
                    <span className="jv-ask">Not available</span>
                  )}
                </div>
              </li>
            ))}
          </ul>
        </section>
      )}

      <CinemaSheet open={sheetOpen} title={s.title} subtitle={info} onClose={() => { setSheetOpen(false); setConfirming(false); }}>
        <CinemaSheetGroup label="Journey options">
          {customOrder && (
            <button className="cs-item" data-nav type="button" onClick={() => { resetOrder(); setSheetOpen(false); }}>
              <span>Reset custom order</span>
              <span className="cs-hint">Original arc</span>
            </button>
          )}
          {buttons
            .filter((b) => b !== "play")
            .map((b) => (
              <button
                data-nav
                key={b}
                className={`cs-item${b === "drop" || b === "dropConfirm" ? " danger" : ""}`}
                type="button"
                disabled={saving && b !== "dropCancel"}
                onClick={() => pressStatus(b)}
              >
                <span>{btnLabel(b, activeStep?.title ?? null, resumes(activeStep))}</span>
              </button>
            ))}
          {confirming && <p className="cs-note">Drop this journey? It leaves your rows; you can still open it again later.</p>}
        </CinemaSheetGroup>
      </CinemaSheet>
    </div>
  );
}
