// "Find subtitles" for one Jellyfin item (movie / episode), from Details and from the player's track menu.
// Keyboard / remote: arrows (and Tab) stay inside the dialog, Escape / Back close it (or cancel a running search).
import { useEffect, useReducer, useRef, useState, type KeyboardEvent } from "react";
import "./SubtitleSearchDialog.css";
import { currentStreams, downloadSubtitle, refreshAfterDownload, searchSubtitles } from "../api/subtitles";
import type { Item } from "../api/jellyfin";
import { SheetClose, useEscapeClose } from "./BackArrow";
import { nextFocus, tabTarget } from "../lib/trackMenu.ts";
import { NONE_FOUND, SEARCH_TIMEOUT_MS, addedMessage, pickBest, pickedLabel, classifyError, defaultSearchLanguage, errorMessage, initialPhase, languageChoices, languageName, reduce, resultFlags, resultMeta, type RemoteSubtitle } from "../lib/remoteSubtitles.ts";

export interface SubtitleSearchBackend {
  search: (language: string, signal: AbortSignal) => Promise<RemoteSubtitle[]>;
  download: (picked: RemoteSubtitle, language: string, signal: AbortSignal) => Promise<{ listed: boolean | null; turnedOn?: boolean }>;
}

export type SubtitleSearchDialogProps = {
  itemId: string;
  title: string;
  /** MediaSource whose streams are watched for the new track (the playing one); default: the first. */
  sourceId?: string;
  subtitleLangs?: readonly string[];
  where: "page" | "player";
  onClose: () => void;
  /** a new track is listed: the refreshed item (so the caller can update its streams); true = the caller turned it on */
  onAdded?: (item: Item) => boolean | void;
  /** One-press "Get subtitles": the best match (TV ranker) of the first answer is downloaded at once (the list stays visible). */
  quick?: { fileName: string | null };
  /** Alternate search/download backend (IPTV films & episodes); omit for Jellyfin library items. */
  backend?: SubtitleSearchBackend;
};

/** Back to where the dialog was opened from; if that control is gone (player controls re-rendered), the player's play button or its container. */
function restoreFocus(opener: HTMLElement | null) {
  if (opener?.isConnected) return opener.focus();
  const fallback = document.querySelector<HTMLElement>('.player button[aria-label="Play"], .player [data-nav]') ?? document.querySelector<HTMLElement>(".player");
  if (fallback) {
    if (!fallback.hasAttribute("tabindex") && fallback.tagName === "DIV") fallback.tabIndex = -1;
    fallback.focus();
  }
}

export function SubtitleSearchDialog({ itemId, title, sourceId, subtitleLangs, where, onClose, onAdded, quick, backend }: SubtitleSearchDialogProps) {
  const [state, dispatch] = useReducer(reduce, initialPhase);
  const [language, setLanguage] = useState(() => defaultSearchLanguage(subtitleLangs));
  const box = useRef<HTMLDivElement>(null);
  const ctl = useRef<AbortController | null>(null);
  const poll = useRef<AbortController | null>(null);
  const opener = useRef<HTMLElement | null>(document.activeElement as HTMLElement | null);
  const alive = useRef(true);
  const seqs = useRef(0);
  const [elapsed, setElapsed] = useState(0);
  const busy = state.phase === "searching" || state.phase === "downloading";

  const search = (lang: string) => {
    if (state.phase === "downloading") return;
    ctl.current?.abort();
    const c = new AbortController();
    ctl.current = c;
    setLanguage(lang);
    const seq = ++seqs.current;
    dispatch({ type: "search", seq, language: lang });
    (backend ? backend.search(lang, c.signal) : searchSubtitles(itemId, lang, c.signal)).then(
      (results) => alive.current && dispatch({ type: "found", seq, results }),
      (e) => alive.current && dispatch({ type: "failed", seq, error: classifyError(e) }),
    );
  };

  const download = async (picked: RemoteSubtitle) => {
    if (state.phase === "downloading") return;
    const seq = ++seqs.current;
    dispatch({ type: "download", seq, picked });
    try {
      if (backend) {
        poll.current = new AbortController();
        const r = await backend.download(picked, language, poll.current.signal);
        turnedOn.current = r.turnedOn === true;
        if (alive.current) dispatch({ type: "added", seq, listed: r.listed });
        return;
      }
      // null = the list before the download could not be read: a new track can't be told from an old one, so don't guess
      const before = await currentStreams(itemId, sourceId).catch(() => null);
      await downloadSubtitle(itemId, picked.id);
      if (!before) {
        if (alive.current) dispatch({ type: "added", seq, listed: null });
        return;
      }
      poll.current = new AbortController();
      const r = await refreshAfterDownload(itemId, before, sourceId, poll.current.signal);
      if (r.listed && r.item) turnedOn.current = onAdded?.(r.item) === true; // also when the dialog was closed meanwhile but the track did show up
      if (alive.current) dispatch({ type: "added", seq, listed: r.listed });
    } catch (e) {
      if (alive.current) dispatch({ type: "failed", seq, error: classifyError(e) });
    }
  };

  // Get subtitles: the first answer's best match is downloaded straight away. Only the first answer: an empty one, an error or a
  // cancel uses up the auto-pick too, so a later search (another language) lists results for the person to pick, as usual.
  const autoPicked = useRef(false);
  const turnedOn = useRef(false);
  const [picked, setPicked] = useState<string | null>(null);
  useEffect(() => {
    if (!quick || autoPicked.current || state.phase === "searching" || (state.phase === "idle" && !("note" in state && state.note))) return;
    autoPicked.current = true;
    if (state.phase !== "results") return;
    const best = pickBest(state.results, quick.fileName);
    if (best) {
      setPicked(pickedLabel(best));
      void download(best);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [state.phase]);

  // Open: search straight away in the default language, like the TV
  useEffect(() => {
    search(language);
    return () => {
      alive.current = false;
      ctl.current?.abort();
      poll.current?.abort(); // stop waiting for the track list; the download itself stays on the server
      restoreFocus(opener.current);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // Escape / Back: cancel a search first, otherwise close (a running download keeps going on the server; closing is allowed)
  useEscapeClose(() => {
    if (state.phase === "searching") {
      ctl.current?.abort();
      dispatch({ type: "cancel" });
    } else onClose();
  });

  useEffect(() => {
    if (state.phase !== "searching") return;
    setElapsed(0);
    const t0 = Date.now();
    const t = setInterval(() => setElapsed(Math.floor((Date.now() - t0) / 1000)), 1000);
    return () => clearInterval(t);
  }, [state.phase, state.seq]);

  // Focus follows the state: the first result, else the primary button
  useEffect(() => {
    const root = box.current;
    if (!root) return;
    const want = state.phase === "results" ? root.querySelector<HTMLElement>("[data-result]") : root.querySelector<HTMLElement>("[data-autofocus]");
    (want ?? root).focus();
  }, [state.phase, state.seq]);

  const onKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if (e.ctrlKey || e.metaKey || e.altKey) return;
    const els = Array.from(box.current?.querySelectorAll<HTMLElement>("[data-nav]") ?? []).filter((el) => !(el as HTMLButtonElement).disabled);
    const cur = els.indexOf(document.activeElement as HTMLElement);
    if (e.key === "Tab") {
      e.preventDefault();
      els[tabTarget(els.length, cur, e.shiftKey)]?.focus();
    } else if (e.key === "ArrowDown" || e.key === "ArrowUp" || e.key === "ArrowLeft" || e.key === "ArrowRight") {
      // Keep the arrows inside the dialog: the page / player behind must not get them (or its spatial nav)
      e.preventDefault();
      e.stopPropagation();
      const k = e.key === "ArrowDown" || e.key === "ArrowRight" ? "ArrowDown" : "ArrowUp";
      const dis = els.map(() => false);
      els[nextFocus(dis, cur < 0 ? 0 : cur, k)]?.focus();
    } else if (e.key === " " || e.key === "Enter" || e.key === "k") {
      e.stopPropagation(); // the player's play/pause must not run behind the dialog
    }
  };

  const results = "results" in state ? state.results : [];
  const unavailableError = state.phase === "error" && state.error.unavailable === true;
  const showList = state.phase === "results" || state.phase === "downloading" || state.phase === "added" || (state.phase === "error" && state.action === "download" && !unavailableError);

  let status: string | null = null;
  if (state.phase === "searching") status = `Searching subtitle providers for ${languageName(state.language)}. This can take up to a minute.`;
  else if (state.phase === "downloading") status = picked ? `${picked}. Downloading...` : `Downloading "${state.picked.name}"...`;
  else if (state.phase === "added") status = where === "player" && state.listed && turnedOn.current ? `Added "${state.picked.name}" and turned it on.` : addedMessage(state.listed, where, state.picked.name);
  else if (state.phase === "empty") status = NONE_FOUND;
  else if (state.phase === "error") status = errorMessage(state.error, state.action);
  else if (state.phase === "idle" && state.note) status = state.note;

  return (
    <div className="subs-back" onClick={onClose}>
      <div ref={box} className="subs-dialog" role="dialog" aria-modal="true" aria-label={`Find subtitles for ${title}`} tabIndex={-1} onClick={(e) => e.stopPropagation()} onKeyDown={onKeyDown}>
        <SheetClose onClose={onClose} />
        <h2>{quick ? "Get subtitles" : "Find subtitles"}</h2>
        <p className="subs-title">{title}</p>
        {!unavailableError && (
          <div role="radiogroup" aria-label="Subtitle language" className="subs-langs">
            {languageChoices(subtitleLangs, language).map((l) => (
              <button key={l} type="button" role="radio" aria-checked={l === language} data-nav className={`chip${l === language ? " on" : ""}`} disabled={state.phase === "downloading"} onClick={() => l !== language && search(l)}>
                {languageName(l)}
              </button>
            ))}
          </div>
        )}
        <p role="status" aria-live="polite" className={`subs-status${state.phase === "error" ? " err" : ""}`}>
          {status}
          {state.phase === "searching" && <span aria-hidden="true" className="subs-elapsed"> {elapsed} s of {SEARCH_TIMEOUT_MS / 1000} s</span>}
        </p>
        {showList && (
          <ul className="subs-list" aria-label="Subtitle results">
            {results.map((r) => {
              const flags = resultFlags(r);
              return (
                <li key={r.id}>
                  <button type="button" data-nav data-result className="subs-result" disabled={busy} onClick={() => void download(r)} aria-label={`Download ${r.name}. ${[resultMeta(r), ...flags].join(". ")}`}>
                    <span className="subs-name">{r.name}</span>
                    <span className="subs-meta">{resultMeta(r)}</span>
                    {flags.length > 0 && <span className="subs-flags">{flags.join(" · ")}</span>}
                  </button>
                </li>
              );
            })}
          </ul>
        )}
        <div className="subs-actions">
          {state.phase === "searching" && (
            <button type="button" className="btn" data-nav data-autofocus onClick={() => { ctl.current?.abort(); dispatch({ type: "cancel" }); }}>
              Cancel search
            </button>
          )}
          {!unavailableError && (state.phase === "error" || state.phase === "empty" || state.phase === "idle") && (
            <button type="button" className="btn" data-nav data-autofocus onClick={() => search(language)}>
              {state.phase === "error" && state.action === "search" ? "Try again" : "Search again"}
            </button>
          )}
          <button type="button" className="btn" data-nav data-autofocus={state.phase === "added" || unavailableError || undefined} onClick={onClose}>
            {state.phase === "added" ? "Done" : "Close"}
          </button>
        </div>
      </div>
    </div>
  );
}
