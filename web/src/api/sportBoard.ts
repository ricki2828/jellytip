// The sport board's one store: the Home row and the Sport page read the same answer, and only one request chain runs however many
// of them are on screen. Rules (when to ask, what an answer means, which screens show) are pure, in lib/sportBoard.ts.
import { useEffect, useMemo, useState } from "react";
import { hasLiveTv, iptvGet } from "./iptv";
import { afterStartup } from "../lib/startup";
import { deviceZone } from "../lib/recap";
import { browserEnv } from "../lib/visiblePoll";
import { MUTED_EVENT } from "./sportTaste";
import { ageOf, boardMode, nextAskIn, outcomeOf, parseBoard, parseGames, REST, startBoardPoll, type Board, type BoardGame, type BoardMode, type Outcome, type SectionKey } from "../lib/sportBoard";

const EVENT = "jellytip-sport-board";
const SEEN = "jellytip.sportBoard"; // "1" / "0": whether the server had the board last time (about the server, not the person)

/** The newest answer (Home asks for a short one, without the sections) and the newest whole one (the page's). */
let board: Board | null = null;
let receivedAt = 0;
let whole: Board | null = null;
let wholeAt = 0;
/** Sport pages on show: while there is one, the whole board is asked for. */
let pages = 0;
let outcome: Outcome | null = null;
let status = 0;
let failures = 0;
let lastAsk = 0;
/** Bumped on an account switch: an answer asked for the last person is dropped. */
let generation = 0;
/** Home found no Live TV for this person, so it never asked (the page still may: the server's own 401 / 403 is the last word). */
let noLiveTv = false;
/** Bumped when the chain must start again: a new person, or Live TV switched on. */
let epoch = 0;
let inflight: Promise<void> | null = null;
let again: Promise<void> | null = null;
/** Screens on show that need the board: the chain runs while there is one. */
let subs = 0;
let poll: { stop(): void; replan(): void } | null = null;
/** Leagues opened with Show: their full lists, asked again with every new board. */
interface Opened {
  section: SectionKey;
  group: string;
  items: BoardGame[] | null;
  failed: boolean;
}
const opened = new Map<string, Opened>();
const openKey = (section: SectionKey, group: string) => `${section}|${group}`;

const emit = () => window.dispatchEvent(new Event(EVENT));
const remembered = (): boolean | null => {
  try {
    const v = localStorage.getItem(SEEN);
    return v === "1" ? true : v === "0" ? false : null;
  } catch {
    return null;
  }
};
const remember = (on: boolean) => {
  try {
    localStorage.setItem(SEEN, on ? "1" : "0");
  } catch {
    // private mode: asked afresh each time
  }
};
const url = (q = "") => `v1/iptv/sport/board?tz=${encodeURIComponent(deviceZone())}${q}`;
const get = (q?: string) => iptvGet<unknown>(url(q)).catch(() => ({ status: 0, data: null as unknown }));
const ended = () => outcome === "missing" || outcome === "refused";

/** Ask now. `force`: something was just changed (a recording, a mute), so an answer already on its way is not enough. */
export function refreshBoard(force = false): Promise<void> {
  if (ended()) return Promise.resolve();
  if (inflight) return force ? (again ??= inflight.then(() => ((again = null), refreshBoard(true)))) : inflight;
  const gen = generation;
  lastAsk = Date.now();
  const forHome = pages === 0;
  const p = get(forHome ? "&view=home" : "").then((a) => {
    if (gen !== generation) return;
    const b = a.status === 200 ? parseBoard(a.data) : null;
    outcome = outcomeOf(a.status, !!b);
    status = a.status;
    if (b) {
      board = b;
      receivedAt = Date.now();
      failures = 0;
      remember(true);
      if (b.full) {
        whole = b;
        wholeAt = receivedAt;
        for (const o of opened.values()) void load(o);
      }
    } else {
      failures++; // the last good list stays, with its age
      if (outcome === "missing") remember(false);
      if (ended()) {
        board = whole = null;
        opened.clear();
      }
    }
    emit();
  });
  inflight = p.finally(() => {
    if (gen !== generation) return;
    inflight = null;
    // The page opened while Home's short question was out: its sections are still missing
    if (forHome && pages > 0 && board && !board.full && !again) void refreshBoard();
    poll?.replan();
  });
  return inflight;
}

async function load(o: Opened): Promise<void> {
  const gen = generation;
  const a = await get(`&section=${o.section}${o.group === REST ? "" : `&group=${encodeURIComponent(o.group)}`}`);
  if (gen !== generation || opened.get(openKey(o.section, o.group)) !== o) return;
  if (a.status === 200) {
    o.items = parseGames((a.data as { items?: unknown } | null)?.items);
    o.failed = false;
  } else o.failed = true; // a list already open stays as it was
  emit();
}
/** Show / hide a league's full list. */
export function toggleGroup(section: SectionKey, group: string): void {
  const k = openKey(section, group);
  if (opened.has(k)) opened.delete(k);
  else {
    const o: Opened = { section, group, items: null, failed: false };
    opened.set(k, o);
    void load(o);
  }
  emit();
}
export function retryGroup(section: SectionKey, group: string): void {
  const o = opened.get(openKey(section, group));
  if (!o) return;
  o.failed = false;
  emit();
  void load(o);
}
export const groupState = (section: SectionKey, group: string): Readonly<Opened> | null => opened.get(openKey(section, group)) ?? null;

/** A game by its fixture id anywhere on the board, folded leagues included. "failed" = could not look everywhere. */
export async function findByFid(fid: string): Promise<BoardGame | "missing" | "failed"> {
  const b = whole;
  const here = b && [...b.sections.live.items, ...b.sections.later.items, ...b.sections.week.items, ...b.sections.replays.items, ...b.row].find((g) => g.fid === fid);
  if (here) return here;
  const folded = (["live", "later", "week", "replays"] as const).filter((k) => b?.sections[k].groups.length);
  const all = await Promise.all(folded.map((k) => get(`&section=${k}`)));
  for (const a of all) {
    const g = a.status === 200 ? parseGames((a.data as { items?: unknown } | null)?.items).find((x) => x.fid === fid) : null;
    if (g) return g;
  }
  return b !== board || all.some((a) => a.status !== 200) ? "failed" : "missing";
}

function start() {
  if (poll) return;
  poll = startBoardPoll(refreshBoard, () => (ended() ? null : nextAskIn({ now: Date.now(), lastAsk, board, failures })), {
    ...browserEnv(),
    now: () => Date.now(),
    setTimeout: (fn, ms) => window.setTimeout(fn, ms),
    clearTimeout: (t) => window.clearTimeout(t as number),
  });
}

window.addEventListener("jellytip-session", () => {
  generation++;
  epoch++;
  noLiveTv = false;
  board = whole = null;
  outcome = null;
  status = failures = lastAsk = receivedAt = wholeAt = 0;
  inflight = again = null;
  opened.clear();
  poll?.stop();
  poll = null;
  emit(); // readers on screen start again for the new person
});
window.addEventListener(MUTED_EVENT, () => {
  if (subs > 0) void refreshBoard(true);
});
// Live TV was switched on (or shared) for this person: a refusal may no longer hold
window.addEventListener("jellytip-iptv", () => {
  if (outcome !== "refused" && !noLiveTv) return;
  if (outcome === "refused") outcome = null;
  noLiveTv = false;
  epoch++;
  emit();
});

export interface BoardView {
  mode: BoardMode;
  board: Board | null;
  receivedAt: number;
  /** The last request failed (the board, if any, is the last good one). */
  failing: boolean;
  status: number;
  /** The whole board is the newest answer (Home's short ones since then would leave it behind). */
  current: boolean;
}
const view = (page = false): BoardView => ({ mode: boardMode({ hasBoard: !!board, outcome: outcome ?? (noLiveTv ? "refused" : null), status, remembered: remembered() }), board: page ? whole : board, receivedAt: page ? wholeAt : receivedAt, failing: failures > 0, status, current: !!whole && whole === board });
export const boardAge = (v: BoardView, nowMs: number): number => (v.board ? ageOf(v.board, v.receivedAt, nowMs) : 0);

/** What is known now; follows the store without asking anything. `page`: the whole board, not Home's short one. */
export function useBoardView(page = false): BoardView {
  const [, tick] = useState(0);
  useEffect(() => {
    const on = () => tick((n) => n + 1);
    window.addEventListener(EVENT, on);
    on(); // an answer between the first paint and this effect
    return () => window.removeEventListener(EVENT, on);
  }, []);
  return view(page);
}

/**
 * Keeps the board asked for while mounted and says which screens to show; redraws only when that changes. `home`: after the first
 * screen's own requests, and only for someone with Live TV (the page asks at once: the server's 401 / 403 answers for it).
 */
export function useBoardMode(home: boolean): BoardMode {
  const [mode, setMode] = useState(() => view().mode);
  const [round, setRound] = useState(epoch);
  useEffect(() => {
    const on = () => {
      setMode(view().mode);
      setRound(epoch);
    };
    window.addEventListener(EVENT, on);
    on();
    return () => window.removeEventListener(EVENT, on);
  }, []);
  useEffect(() => {
    let alive = true;
    let counted = false;
    const begin = async () => {
      if (home) {
        await afterStartup();
        if (!alive) return;
        if (!(await hasLiveTv())) {
          if (alive && !board && outcome == null) {
            noLiveTv = true;
            emit();
          }
          return;
        }
        if (!alive) return;
      }
      counted = true;
      subs++;
      if (!home) pages++;
      start();
      if (!home && board && whole !== board) void refreshBoard(true); // Home's short answer has no sections
    };
    void begin();
    return () => {
      alive = false;
      if (counted && !home) pages--;
      if (counted && --subs === 0) {
        poll?.stop();
        poll = null;
      }
    };
  }, [home, round]);
  return mode;
}

/** For links and labels elsewhere: is the Sport page the board's? Never asks. */
export function useBoardOn(): boolean {
  const v = useBoardView();
  return v.mode === "board" || (v.mode === "unknown" && remembered() === true);
}

/** Device time in ms, moving every few seconds while looked at, and at once on return. */
export function useNowMs(): number {
  const [now, set] = useState(() => Date.now());
  const env = useMemo(browserEnv, []);
  useEffect(() => {
    const up = () => set(Date.now());
    const t = window.setInterval(() => !env.hidden() && up(), 5_000);
    const off = env.onVisible(up);
    window.addEventListener(EVENT, up);
    return () => {
      window.clearInterval(t);
      off();
      window.removeEventListener(EVENT, up);
    };
  }, [env]);
  return now;
}
