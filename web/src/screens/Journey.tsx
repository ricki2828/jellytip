// #/journeys/<id> — System 2030 Journeys Monograph:
// Full-bleed 2.39:1 active chapter stage + interactive playable-only Visual Filmstrip Scrubber.
// Supports clicking into full film Details, reordering playable steps, and tucking unavailable films cleanly out of the way.
import { LoadError } from "../components/LoadError";
import { failureMessage } from "../lib/loadError";
import { useEffect, useMemo, useRef, useState } from "react";
import { journeyAction, journeyEvent, useJourney } from "../api/journeysV1";
import { uid } from "../api/jellyfin";
import { flashNote } from "../components/TasteButtons";
import { Backdrop } from "../components/Backdrop";
import { CinemaSheet, CinemaSheetGroup } from "../components/CinemaSheet";
import { heroArt } from "../components/JourneyHero";
import { back, go, isRestoring } from "../lib/router";
import { focusFirst } from "../lib/spatial";
import {
  askLabel, askText, btnLabel, canAsk, dot, facts, kicker, missingReason, nowIndex, pathButtons, pathInfo, stepAction, stepDetailsPath, TOAST_ADDED,
  sayWhenSaved, TOAST_DROPPED, TOAST_REMOVED, yourJourneyLine, type JvBtn, type JvJourney, type JvStep,
} from "../lib/journeysV1";
import { moveKey, partitionSteps, readJourneyOrder, writeJourneyOrder } from "../lib/journeyOrder";
import { playStep, useResumable } from "./journeyPlay";
import { playWord } from "../lib/playLabel";
import { askKey, useAsks } from "./useAsks";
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
  const { playable, unavailable } = useMemo(() => partitionSteps(j.steps, customOrder), [j.steps, customOrder]);

  const defaultNowOrig = nowIndex(j.steps);
  // Active playable step in the Monograph: first unseen playable in custom order, else server's nowIndex, else step 0
  const tonightPos = useMemo(() => {
    if (!playable.length) return 0;
    if (customOrder) {
      const firstUnseen = playable.findIndex((p) => !p.step.seen && !p.step.skipped);
      if (firstUnseen >= 0) return firstUnseen;
    }
    const srvPos = defaultNowOrig != null ? playable.findIndex((p) => p.origIndex === defaultNowOrig) : -1;
    return srvPos >= 0 ? srvPos : 0;
  }, [playable, customOrder, defaultNowOrig]);

  const [selectedKey, setSelectedKey] = useState<string | null>(null);
  const activePos = useMemo(() => {
    if (!playable.length) return -1;
    if (selectedKey) {
      const idx = playable.findIndex((p) => p.key === selectedKey);
      if (idx >= 0) return idx;
    }
    return tonightPos;
  }, [playable, selectedKey, tonightPos]);

  const activeEntry = activePos >= 0 ? playable[activePos] : null;
  const activeStep = activeEntry?.step ?? (defaultNowOrig != null ? j.steps[defaultNowOrig] : null);

  const [showUnavailable, setShowUnavailable] = useState(false);
  const [sheetOpen, setSheetOpen] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const { asks, ask } = useAsks(id, j.steps);
  const resumes = useResumable(j.steps);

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
    if (activePos < 0) return;
    const keys = playable.map((p) => p.key);
    const nextKeys = moveKey(keys, activePos, delta);
    if (!nextKeys) return;
    setCustomOrder(nextKeys);
    writeJourneyOrder(userId, id, nextKeys);
    flashNote(delta < 0 ? `Moved ${activeEntry?.step.title} earlier` : `Moved ${activeEntry?.step.title} later`);
  };

  const resetOrder = () => {
    setCustomOrder(null);
    writeJourneyOrder(userId, id, null);
    flashNote("Restored original journey order");
  };

  const activeDetails = activeStep ? stepDetailsPath(activeStep) : null;
  const art = heroArt(s, activeStep);
  const line =
    activePos >= 0
      ? `Chapter ${String(activePos + 1).padStart(2, "0")} of ${String(playable.length).padStart(2, "0")}${activePos === tonightPos ? " · Tonight" : activeStep?.seen ? " · Watched" : ""}`
      : yourJourneyLine(s.title, s.status, defaultNowOrig, j.steps.length) ?? kicker(KIND[s.kind] ?? "Journey", 0, j.steps.length);
  const info = pathInfo(s, playable.length, j.maxRating);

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
          {art ? <Backdrop url={art} focal={null} /> : <div className="jv-hero-fallback" aria-hidden />}
          <div className="jv-mono-scrim" aria-hidden />
          <div className="jv-mono-content">
            <span className="jv-chapter-tag tabular">{line}</span>
            <h2 className="jv-chapter-title">
              {activeStep ? (
                <>
                  {activeStep.title}
                  {activeStep.year ? <span className="jv-year"> ({activeStep.year})</span> : null}
                </>
              ) : (
                s.title
              )}
            </h2>
            {activeStep && <div className="jv-chapter-facts tabular">{facts(activeStep)}</div>}
            {(activeStep?.why || j.premise) && <p className="jv-liner-note">{activeStep?.why ?? j.premise}</p>}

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
              {activeEntry && playable.length > 1 && (
                <div className="jv-reorder-group" role="group" aria-label="Change film order">
                  <button
                    className="btn icon-btn"
                    type="button"
                    data-nav
                    disabled={activePos <= 0}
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
                    disabled={activePos >= playable.length - 1}
                    onClick={() => reorder(1)}
                    aria-label="Move later in journey"
                    title="Move later"
                  >
                    <svg viewBox="0 0 24 24" aria-hidden><path d="M9 6l6 6-6 6" /></svg>
                  </button>
                </div>
              )}
              {activeEntry && activePos === tonightPos && !activeEntry.step.seen && !!activeEntry.step.tmdbId && (
                <button className="btn ghost" type="button" data-nav onClick={() => skip(activeEntry.step)}>
                  Skip
                </button>
              )}
            </div>
          </div>
        </div>

        {/* Interactive Playable-Only Visual Filmstrip Scrubber (Zero Unavailable Clutter) */}
        {playable.length > 0 ? (
          <ol className="jv-filmstrip" aria-label="Playable films in this journey">
            {playable.map((entry, idx) => {
              const st = entry.step;
              const isSelected = idx === activePos;
              const isTonight = idx === tonightPos;
              const d = st.seen ? "done" : st.skipped ? "skipped" : isTonight ? "now" : "next";
              const details = stepDetailsPath(st);
              return (
                <li key={entry.key} className="jv-strip-li" data-fid={`jv:${entry.origIndex}`}>
                  <button
                    type="button"
                    data-nav
                    className={`jv-strip-step ${d}${isSelected ? " active" : ""}`}
                    aria-pressed={isSelected}
                    onClick={() => setSelectedKey(entry.key)}
                    onDoubleClick={() => details && go(details)}
                  >
                    <div className="jv-strip-thumb">
                      {st.poster ? (
                        <img src={st.poster} alt="" loading="lazy" draggable={false} />
                      ) : (
                        <span className="jv-strip-fallback">{st.title}</span>
                      )}
                      <span className="jv-strip-num tabular">{String(idx + 1).padStart(2, "0")}</span>
                      {d === "done" && <span className="jv-strip-badge seen">✓</span>}
                      {d === "now" && <span className="jv-strip-badge now">TONIGHT</span>}
                      {d === "skipped" && <span className="jv-strip-badge">SKIPPED</span>}
                    </div>
                    <div className="jv-strip-name">{st.title}</div>
                    <div className="jv-strip-year tabular">{st.year ?? ""}</div>
                  </button>
                </li>
              );
            })}
          </ol>
        ) : (
          <div className="jv-filmstrip-empty">
            <p className="dim">None of the films in this journey are in your library yet.</p>
          </div>
        )}
      </section>

      {/* Unavailable / Gettable Steps Tucked Cleanly Out of the Watch Order */}
      {unavailable.length > 0 && (
        <section className="jv-unavailable">
          <button
            className="jv-unavail-toggle"
            type="button"
            aria-expanded={showUnavailable}
            onClick={() => setShowUnavailable((v) => !v)}
          >
            <span>
              {unavailable.length} {unavailable.length === 1 ? "film" : "films"} not in your library
            </span>
            <span className="jv-unavail-hint">{showUnavailable ? "Hide" : "Show"}</span>
          </button>
          {showUnavailable && (
            <ul className="jv-unavail-list">
              {unavailable.map((entry) => {
                const st = entry.step;
                const act = stepAction(st);
                const k = askKey(st, entry.origIndex);
                const a = asks[k];
                const reason = missingReason(st);
                const d = dot(j.steps, entry.origIndex, defaultNowOrig);
                return (
                  <li key={entry.key} className={`jv-unavail-row ${d}`}>
                    <div className="jv-unavail-info">
                      <span className="jv-unavail-title">
                        {st.title}
                        {st.year ? <span className="jv-year"> ({st.year})</span> : null}
                      </span>
                      {st.why && <p className="jv-unavail-why">{st.why}</p>}
                    </div>
                    <div className="jv-unavail-act">
                      {act === "get" ? (
                        <button
                          className={`btn small jv-get${a ? ` st-${a.state}` : ""}`}
                          disabled={!canAsk(a)}
                          onClick={() => ask(entry.origIndex)}
                        >
                          {askLabel(a)}
                        </button>
                      ) : (
                        <span className="jv-ask">{reason ?? "Unavailable"}</span>
                      )}
                      {act === "get" && a && a.state !== "asking" && <span className={`jv-ask st-${a.state}`}>{askText(a)}</span>}
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
        </section>
      )}

      <CinemaSheet open={sheetOpen} title={s.title} subtitle={info} onClose={() => { setSheetOpen(false); setConfirming(false); }}>
        <CinemaSheetGroup label="Journey Options">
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
