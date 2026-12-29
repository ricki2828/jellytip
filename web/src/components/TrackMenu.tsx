// The ONE audio / subtitle control for both players: trigger + menu (+ "What did they say?" replay).
// Keyboard: Arrow Up/Down/Home/End move, Escape closes and returns focus to the trigger; a click outside closes.
import { useEffect, useId, useRef, useState, type KeyboardEvent, type ReactNode } from "react";
import "./TrackMenu.css";
import { audioSelectable, initialFocus, menuKeyAction, nextFocus, rowTarget, tabTarget, type TrackOption } from "../lib/trackMenu.ts";
import { MODES, modeLabel, type Mode, type Profile } from "../lib/liveBuffer.ts";
import { nudgeLabel } from "../lib/subSync.ts";
import { SUB_BACKGROUNDS, SUB_SIZES, offsetLabel, stepOffset, SUB_OFFSET_MAX, SUB_OFFSET_MIN, type SubtitlePrefs } from "../lib/subtitlePrefs.ts";

export type TrackMenuProps = {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  audio: TrackOption[];
  subtitles: TrackOption[];
  subtitlesOff: boolean;
  onPickAudio: (id: string) => void;
  /** null = Off */
  onPickSubtitle: (id: string | null) => void;
  /** shown when the engine exposes no audio tracks at all (omit to hide the section) */
  audioEmptyNote?: string;
  /** shown instead of the track lists when the engine can't expose tracks, with an optional way out */
  unavailable?: { note: string; action?: { label: string; run: () => void } };
  prefs: SubtitlePrefs;
  onPrefs: (patch: Partial<SubtitlePrefs>) => void;
  /** "What did they say?"; omit when no caption track exists */
  /** `disabled` may be a thunk: it is re-read every 500 ms while the menu is open, so a parent that no longer re-renders on time stays right */
  replay?: { disabled: boolean | (() => boolean); run: () => void };
  /** class of the bar holding trigger (+ replay); carries the positioning */
  barClassName: string;
  triggerClassName?: string;
  onActivity?: () => void;
  extra?: ReactNode;
  /** Live TV only: "Live buffer" row (Auto / Low / Normal / High / Max); shown whether or not the engine exposes tracks */
  liveBuffer?: { mode: Mode; effective: Profile; onPick: (m: Mode) => void };
  /** "Find subtitles…": omit when the playing item can't be searched (live/catch-up/recording/offline) or the account may not manage subtitles */
  findSubtitles?: () => void;
  /** One-press "Get subtitles" (TV port): search, auto-pick the best match, download; same conditions as findSubtitles */
  getSubtitles?: () => void;
  /** True while one-press "Get subtitles" is searching/downloading: row shows busy state and cannot be pressed twice. */
  getSubtitlesBusy?: boolean;
  /** "Auto-match timing" + the earlier/later nudge for the SELECTED subtitle; omit for live/catch-up/recording and offline files */
  timing?: {
    // false = the selected track can't be matched (picture subtitles, or auto-match unavailable): button hidden, nudge stays
    canMatch: boolean;
    status?: "idle" | "matching" | "failed";
    // progress text while matching, the failure message after
    text?: string;
    // small secondary line under "Auto-match timing" (e.g. "Pauses the film for up to a minute")
    matchHint?: string;
    // close the menu right before invoking onMatch (used when auto-match opens its own panel)
    closeOnMatch?: boolean;
    onMatch?: () => void;
    nudge: number;
    onNudge: (dir: 1 | -1) => void;
  };
};

const BTN = "btn small";

export function TrackMenu(p: TrackMenuProps) {
  const { open, onOpenChange, audio, subtitles } = p;
  const trigger = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLDivElement>(null);
  const closeBtn = useRef<HTMLButtonElement>(null);
  const id = useId();
  const wasOpen = useRef(false);
  const replayBtn = useRef<HTMLButtonElement>(null);
  const [, tick] = useState(0);
  const dis = p.replay?.disabled;
  useEffect(() => {
    if (!open || typeof dis !== "function") return;
    const t = window.setInterval(() => tick((n) => n + 1), 500);
    return () => window.clearInterval(t);
  }, [open, typeof dis === "function"]);
  const replayDisabled = typeof dis === "function" ? dis() : !!dis;
  // A focused replay button that becomes disabled would drop focus to <body>: hand it to the trigger
  useEffect(() => {
    if (replayDisabled && document.activeElement === replayBtn.current) trigger.current?.focus();
  }, [replayDisabled]);
  const items = () => Array.from(menu.current?.querySelectorAll<HTMLElement>("[data-track-item]") ?? []);

  // Focus: into the menu on open (active choice first); back to the trigger on close if focus would otherwise be lost.
  useEffect(() => {
    if (open) {
      const els = items();
      const info = els.map((el) => ({ active: el.getAttribute("aria-checked") === "true", disabled: (el as HTMLButtonElement).disabled }));
      const i = initialFocus(info);
      (els[i] ?? menu.current)?.focus();
    } else if (wasOpen.current) {
      const a = document.activeElement;
      if (!a || a === document.body || menu.current?.contains(a)) trigger.current?.focus();
    }
    wasOpen.current = open;
  }, [open]);

  const close = (refocus = true) => {
    onOpenChange(false);
    if (refocus) trigger.current?.focus();
  };

  const onKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    p.onActivity?.();
    const act = menuKeyAction(e.key, e.shiftKey);
    if (act.kind === "pass") return;
    e.stopPropagation();
    if (act.kind === "swallow") return; // let the button's click happen, but nothing reaches playback
    e.preventDefault();
    const els = items();
    const cur = els.indexOf(document.activeElement as HTMLElement);
    const dis = els.map((el) => (el as HTMLButtonElement).disabled);
    if (act.kind === "close") close();
    else if (act.kind === "move") els[cur < 0 ? nextFocus(dis, 0, act.key === "ArrowUp" || act.key === "End" ? "End" : "Home") : nextFocus(dis, cur, act.key)]?.focus();
    else if (act.kind === "tab") {
      // Tab also reaches Close; the arrows stay on the choices
      const all = [...els.filter((_, i) => !dis[i]), ...(closeBtn.current ? [closeBtn.current] : [])];
      all[tabTarget(all.length, all.indexOf(document.activeElement as HTMLElement), act.shift)]?.focus();
    }
    else {
      // Left/Right: along the S/M/L/XL, None/Shadow/Box or Lower/Higher row only
      const row = (document.activeElement as HTMLElement | null)?.closest(".track-appearance-row");
      if (!row) return;
      const rowEls = Array.from(row.querySelectorAll<HTMLElement>("[data-track-item]"));
      const at = rowEls.indexOf(document.activeElement as HTMLElement);
      rowEls[rowTarget(rowEls.map((el) => (el as HTMLButtonElement).disabled), at, act.dir)]?.focus();
    }
  };

  /** Every choice in here, whatever its group, is the same ivory fill when it is the one that counts. */
  const radio = (o: TrackOption, group: string, pick: () => void) => (
    <button key={`${group}${o.id}`} type="button" role="menuitemradio" aria-checked={o.active} data-track-item data-nav disabled={o.disabled} className={`${BTN}${o.active ? " on" : ""}`} onClick={pick}>
      <span className="track-label">
        {o.label}
        {o.detail && <span className="track-detail">{o.detail}</span>}
      </span>
      {o.active && <span className="track-check" aria-hidden="true">✓</span>}
    </button>
  );
  const appearance = (label: string, group: string, values: readonly string[], current: string, set: (v: string) => void, text: (v: string) => string = (v) => v) => (
    <div role="group" aria-label={label} className="track-appearance">
      <span className="menu-head" aria-hidden="true">{label}</span>
      <div className="track-appearance-row">
        {values.map((v) => (
          <button key={`${group}${v}`} type="button" role="menuitemradio" aria-checked={current === v} data-track-item data-nav className={`${BTN}${current === v ? " on" : ""}`} onClick={() => set(v)}>
            {text(v)}
          </button>
        ))}
      </div>
    </div>
  );

  const selectable = audioSelectable(audio);
  const head = (text: string, key: string) => (
    <div className="menu-head" id={`${id}-${key}`} aria-hidden="true">{text}</div>
  );

  return (
    <>
      <div className={p.barClassName}>
        {p.replay && (
          <button ref={replayBtn} type="button" className={`${BTN} track-replay`} data-nav disabled={replayDisabled} onClick={(e) => { e.stopPropagation(); p.replay!.run(); p.onActivity?.(); }} aria-label="What did they say? Replay the last 10 seconds with captions" title="Replay the last 10 seconds with captions">
            What did they say?
          </button>
        )}
        <button
          ref={trigger}
          type="button"
          className={`${BTN} ${p.triggerClassName ?? ""}`}
          data-nav
          aria-haspopup="menu"
          aria-expanded={open}
          aria-controls={open ? `${id}-menu` : undefined}
          onClick={(e) => {
            e.stopPropagation();
            onOpenChange(!open);
            p.onActivity?.();
          }}
        >
          Audio &amp; subtitles
        </button>
      </div>
      {open && <div className="track-scrim" onPointerDown={(e) => e.stopPropagation()} onClick={(e) => { e.preventDefault(); e.stopPropagation(); close(); }} />}
      {open && (
        // CinemaSheet's shape (slide-over, bottom sheet on a phone), but drawn inside the player: a sheet on <body> is invisible
        // while the player is fullscreen. The list scrolls inside it, so no row is ever cut by the edge of a box.
        <aside tabIndex={-1} data-modal className="cs-sheet open track-sheet" onPointerDown={(e) => e.stopPropagation()} onClick={(e) => e.stopPropagation()} onKeyDown={onKeyDown}>
        <div className="cs-head">
          <h3 className="cs-title">Audio &amp; subtitles</h3>
          <button ref={closeBtn} type="button" className="cs-close" aria-label="Close" onClick={() => close()}>
            <svg viewBox="0 0 24 24" aria-hidden>
              <path d="M6 6l12 12M18 6 6 18" />
            </svg>
          </button>
        </div>
        <div ref={menu} id={`${id}-menu`} role="menu" aria-label="Audio and subtitles" tabIndex={-1} className="cs-body">
          {p.unavailable ? (
            <>
              <p role="presentation">{p.unavailable.note}</p>
              {p.unavailable.action && (
                <button type="button" role="menuitem" data-track-item data-nav className={BTN} onClick={() => { close(false); p.unavailable!.action!.run(); }}>
                  {p.unavailable.action.label}
                </button>
              )}
            </>
          ) : (
            <>
              {audio.length > 0 ? (
                <div role="group" aria-labelledby={`${id}-audio`}>
                  {head("Audio", "audio")}
                  {selectable ? audio.map((o) => radio(o, "a", () => { close(); p.onPickAudio(o.id); })) : <p role="presentation">{audio[0].label} (only track)</p>}
                </div>
              ) : (
                p.audioEmptyNote && <p role="presentation">{p.audioEmptyNote}</p>
              )}
              <div role="group" aria-labelledby={`${id}-subs`}>
                {head("Subtitles", "subs")}
                {radio({ id: "off", label: "Off", active: p.subtitlesOff }, "s", () => { close(); p.onPickSubtitle(null); })}
                {subtitles.map((o) => radio(o, "s", () => { close(); p.onPickSubtitle(o.id); }))}
                {p.getSubtitles && (
                  <button
                    type="button"
                    role="menuitem"
                    data-track-item
                    data-nav
                    disabled={p.getSubtitlesBusy}
                    aria-busy={p.getSubtitlesBusy || undefined}
                    className={BTN}
                    onClick={() => { if (p.getSubtitlesBusy) return; close(); p.getSubtitles!(); }}
                  >
                    {p.getSubtitlesBusy ? "Searching for subtitles…" : "Get subtitles"}
                  </button>
                )}
                {p.findSubtitles && (
                  <button type="button" role="menuitem" data-track-item data-nav className={BTN} onClick={() => { close(); p.findSubtitles!(); }}>
                    Find subtitles…
                  </button>
                )}
              </div>
              {p.timing && !p.subtitlesOff && (
                <div role="group" aria-label="Subtitle timing" className="track-timing">
                  <span className="menu-head" aria-hidden="true">Timing<span className="track-timing-val"> · {nudgeLabel(p.timing.nudge)}</span></span>
                  {p.timing.canMatch && p.timing.onMatch && (
                    <button
                      type="button"
                      role="menuitem"
                      data-track-item
                      data-nav
                      className={`${BTN}${p.timing.matchHint ? " track-timing-match" : ""}`}
                      aria-disabled={p.timing.status === "matching"}
                      onClick={() => {
                        if (p.timing!.status === "matching") return;
                        if (p.timing!.closeOnMatch) close(false);
                        p.timing!.onMatch?.();
                      }}
                    >
                      <span className="track-timing-match-label">
                        {p.timing.status === "matching" ? (p.timing.text ?? "Matching…") : "Auto-match timing"}
                      </span>
                      {p.timing.matchHint && p.timing.status !== "matching" && (
                        <span className="track-timing-hint">{p.timing.matchHint}</span>
                      )}
                    </button>
                  )}
                  {p.timing.status === "failed" && p.timing.text && <p role="status" className="track-timing-note">{p.timing.text}</p>}
                  <div className="track-appearance-row">
                    <button type="button" role="menuitem" data-track-item data-nav className={BTN} onClick={() => p.timing!.onNudge(-1)} aria-label="Show subtitles 0.5 seconds earlier">−0.5 s</button>
                    <button type="button" role="menuitem" data-track-item data-nav className={BTN} onClick={() => p.timing!.onNudge(1)} aria-label="Show subtitles 0.5 seconds later">+0.5 s</button>
                  </div>
                </div>
              )}
              {subtitles.length > 0 && (
                <div role="group" aria-label="Subtitle appearance" className="track-appearance-group">
                  {appearance("Size", "z", SUB_SIZES, p.prefs.size, (v) => p.onPrefs({ size: v as SubtitlePrefs["size"] }))}
                  {appearance("Background", "b", SUB_BACKGROUNDS, p.prefs.background, (v) => p.onPrefs({ background: v as SubtitlePrefs["background"] }), (v) => v[0].toUpperCase() + v.slice(1))}
                  <div role="group" aria-label="Position" className="track-appearance">
                    <span className="menu-head" aria-hidden="true">Position · {offsetLabel(p.prefs.offset)}</span>
                    <div className="track-appearance-row">
                      <button type="button" role="menuitem" data-track-item data-nav className={BTN} aria-disabled={p.prefs.offset <= SUB_OFFSET_MIN} onClick={() => p.prefs.offset > SUB_OFFSET_MIN && p.onPrefs({ offset: stepOffset(p.prefs.offset, -1) })} aria-label="Move captions lower">Lower</button>
                      <button type="button" role="menuitem" data-track-item data-nav className={BTN} aria-disabled={p.prefs.offset >= SUB_OFFSET_MAX} onClick={() => p.prefs.offset < SUB_OFFSET_MAX && p.onPrefs({ offset: stepOffset(p.prefs.offset, 1) })} aria-label="Move captions higher">Higher</button>
                    </div>
                  </div>
                </div>
              )}
              {p.extra}
            </>
          )}
          {p.liveBuffer && (
            <div role="group" aria-label="Live buffer" className="track-appearance-group">
              {appearance("Live buffer", "lb", MODES, p.liveBuffer.mode, (v) => p.liveBuffer!.onPick(v as Mode), (v) => modeLabel(v as Mode, p.liveBuffer!.effective))}
            </div>
          )}
        </div>
        </aside>
      )}
    </>
  );
}
