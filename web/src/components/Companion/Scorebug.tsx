// One-line pill in the video's top-right safe area: score, clock, period. Event-driven: it shows when the revealed score / period / a key
// moment changes, hides after 8 s unless pinned (the pill is a button: select it to pin or unpin). Lives inside the video wrap, so it
// moves with the picture when the panel squeezes it. Re-renders itself at 1 Hz only while visible; nothing above it re-renders.
import { memo, useEffect, useRef, useState } from "react";
import { Odo } from "../Odo";
import { SCOREBUG_HIDE_MS, scorebugText, scorebugVisible, tickClock } from "../../lib/companion";
import type { FeedView } from "./useLiveFeed";
import "./Companion.css";

const BUG_OUT_MS = 200;
const PIN_KEY = "jellytip.scorebugPin";
const readPin = () => {
  try {
    return localStorage.getItem(PIN_KEY) === "1";
  } catch {
    return false;
  }
};

export const Scorebug = memo(function Scorebug({ view, panelOpen }: { view: FeedView; panelOpen: boolean }) {
  const [pinned, setPinned] = useState(readPin);
  const [now, setNow] = useState(() => Date.now());
  const clock = tickClock(view.clock, view.sport, view.clockRunning, view.shownAtMs != null ? (now - view.shownAtMs) / 1000 : 0);
  const text = scorebugText({ ...view, clock });
  const visible = !!text && scorebugVisible({ nowMs: now, changedAtMs: view.changedAtMs, pinned, panelOpen });
  // 1 Hz, and only while the pill is on screen or about to be
  useEffect(() => {
    setNow(Date.now());
    // only while the pill is (or is about to be) on screen
    if (!text || panelOpen || !(pinned || (view.changedAtMs != null && Date.now() - view.changedAtMs < SCOREBUG_HIDE_MS))) return;
    const t = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(t);
  }, [view.changedAtMs, pinned, panelOpen, !!text]);
  // Spring slide-in / slide-out instead of an abrupt unmount: stay rendered for the exit (transform + opacity only)
  const lastText = useRef(text);
  if (text) lastText.current = text;
  const [rendered, setRendered] = useState(false);
  const show = !!text && visible;
  useEffect(() => {
    if (show) {
      setRendered(true);
      return;
    }
    const reduced = typeof matchMedia !== "undefined" && matchMedia("(prefers-reduced-motion: reduce)").matches;
    const t = window.setTimeout(() => setRendered(false), reduced ? 0 : BUG_OUT_MS);
    return () => window.clearTimeout(t);
  }, [show]);
  const shown = text ?? lastText.current;
  if (!shown || (!show && !rendered)) return null;
  const toggle = () => {
    const n = !pinned;
    setPinned(n);
    if (!n) (document.activeElement as HTMLElement | null)?.blur(); // it may vanish now: do not leave focus on a removed button
    try {
      localStorage.setItem(PIN_KEY, n ? "1" : "0");
    } catch {
      /* private mode: pinned for this session */
    }
  };
  return (
    <button type="button" className={`cp-bug${pinned ? " pinned" : ""}${show ? "" : " out"}`} disabled={!show} data-nav={(show && pinned) || undefined} tabIndex={show && pinned ? undefined : -1} aria-pressed={pinned} title={pinned ? "Unpin the score" : "Keep the score on screen"} onClick={toggle}>
      <b>{shown.teams[0]}</b>
      <span className="cp-bug-score">
        <Odo value={shown.score[0]} /> – <Odo value={shown.score[1]} />
      </span>
      <b>{shown.teams[1]}</b>
      {shown.when && <span className="cp-bug-when">{shown.when}</span>}
    </button>
  );
});
