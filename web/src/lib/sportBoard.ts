// The sport board: one list of games made by the server (GET v1/iptv/sport/board), shown as one Home row and one Sport page.
// Contract: ~/ai/plans/jellytip-sport-board.md. This file is the words, the order and the rules; pure, tested in
// web/test/sportBoard.test.ts. What is live comes from the server's `state` and `sure`; the device clock makes the words, and
// only fills the gap between a kick-off and the next answer (such a game says "On now", never "Live now").
import { plainName } from "./channelName.ts";
import { clock } from "./tonightTimeline.ts";
import { partAt } from "./dayPart.ts";
import { parseFailFor } from "./streamFail.ts";
import { parseQuality } from "./sport.ts";
import { liveExtrasQuery, targetPath, type LiveExtras } from "./iptvPlay.ts";
import type { UpChannel, UpEvent } from "./upcoming.ts";
import { SPORTS } from "./sportMute.ts";

export type SectionKey = "live" | "later" | "week" | "replays";
export const SECTION_KEYS: readonly SectionKey[] = ["live", "later", "week", "replays"];
export type BoardState = "live" | "soon" | "later" | "replay";

export interface BoardTeam {
  name: string;
  short: string | null;
  logo: string | null;
  color: string | null;
  teamId: string | null;
}
export interface BoardChannel extends UpChannel {
  catchupDays: number;
  /** A channel made for one event: its name is the event's own text, not a channel name. */
  event: boolean;
}
export interface BoardGame {
  key: string;
  title: string;
  home: BoardTeam | null;
  away: BoardTeam | null;
  league: string | null;
  leagueKey: string | null;
  sport: string | null;
  /** The name a mute is saved by ("nba"); `sport` is a broader word. */
  sportName: string | null;
  stage: string | null;
  start: number;
  stop: number;
  state: BoardState;
  sure: boolean;
  yours: boolean;
  channels: BoardChannel[];
  /** How many channels have it; `channels` is the best few. */
  channelsTotal: number;
  fid: string | null;
  matchId: string | null;
  eventKey: string | null;
  reminderId: string | number | null;
  recordingId: string | number | null;
  recordable: boolean;
  note: "Highlights" | "Replay" | "Full game" | null;
  /** The guide programme on channels[0]; null = the guide has none (a channel made for one event). */
  slotStart: number | null;
  slotStop: number | null;
  startOver: boolean;
  /** A photo that shows the sport (a path on the companion's art proxy); null = none, or an older server. */
  art: string | null;
  /** Set here, never by the server: the game left the list while its place was being held. */
  gone?: boolean;
}
export interface BoardGroup {
  key: string;
  label: string;
  count: number;
}
export interface BoardSection {
  total: number;
  items: BoardGame[];
  groups: BoardGroup[];
}
export interface Board {
  /** False = Home's short answer: the row and how many are on, no sections. */
  full: boolean;
  now: number;
  updatedAt: number;
  partial: boolean;
  row: BoardGame[];
  sections: Record<SectionKey, BoardSection>;
}

// ---------- parsing ----------
const obj = (v: unknown): Record<string, unknown> | null => (v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : null);
const str = (v: unknown): string | null => (typeof v === "string" && v.trim() ? v.trim() : null);
const num = (v: unknown): number | null => (typeof v === "number" && Number.isFinite(v) ? v : null);
const id = (v: unknown): string | number | null => (typeof v === "string" && v ? v : typeof v === "number" ? v : null);
const list = (v: unknown): unknown[] => (Array.isArray(v) ? v : []);
const COLOR = /^#[0-9a-f]{6}$/i;

function team(raw: unknown): BoardTeam | null {
  const o = obj(raw);
  const name = str(o?.name) ?? str(o?.short);
  if (!o || !name) return null;
  const c = str(o.color);
  const color = c && COLOR.test(c) ? c : c && COLOR.test(`#${c}`) ? `#${c}` : null;
  return { name, short: str(o.short), logo: str(o.logo), color, teamId: str(o.teamId) };
}
function channel(raw: unknown): BoardChannel | null {
  const c = obj(raw);
  const cid = str(c?.id);
  if (!c || !cid) return null;
  return { id: cid, name: str(c.name) ?? "Channel", num: num(c.num), logo: str(c.logo), quality: parseQuality(c.quality), lastFail: parseFailFor(cid, c.lastFail), catchupDays: num(c.catchupDays) ?? 0, event: c.event === true };
}
const STATES: readonly string[] = ["live", "soon", "later", "replay"];

/** Unusable items (no key, title, time or a state we know) and repeats are dropped. */
export function parseGames(raw: unknown): BoardGame[] {
  const out: BoardGame[] = [];
  const seen = new Set<string>();
  for (const x of list(raw)) {
    const o = obj(x);
    const key = str(o?.key);
    const title = str(o?.title);
    const start = num(o?.start);
    const stop = num(o?.stop);
    if (!o || !key || !title || start == null || stop == null || seen.has(key) || !STATES.includes(o.state as string)) continue;
    seen.add(key);
    const ids = new Set<string>();
    const channels = list(o.channels)
      .map(channel)
      .filter((c): c is BoardChannel => !!c && !ids.has(c.id) && !!ids.add(c.id));
    out.push({
      key, title, start, stop, channels,
      home: team(o.home), away: team(o.away),
      league: str(o.league), leagueKey: str(o.leagueKey), sport: str(o.sport), sportName: str(o.sportName), stage: str(o.stage),
      state: o.state as BoardState, art: str(o.art),
      sure: o.sure === true, yours: o.yours === true,
      channelsTotal: Math.max(channels.length, num(o.channelsTotal) ?? 0),
      fid: str(o.fid), matchId: str(o.matchId), eventKey: str(o.eventKey),
      reminderId: id(o.reminderId), recordingId: id(o.recordingId), recordable: o.recordable === true,
      note: o.note === "Highlights" || o.note === "Replay" || o.note === "Full game" ? o.note : null,
      slotStart: num(o.slotStart), slotStop: num(o.slotStop), startOver: o.startOver === true,
    });
  }
  return out;
}

/** The key of the line for replays past the few the board sends (of leagues that are not folded into a line of their own). */
export const REST = "*";

/** null = not a board (a 200 that is something else counts as a failed answer, never as "no games"). */
export function parseBoard(raw: unknown): Board | null {
  const o = obj(raw);
  const now = num(o?.now);
  if (!o || now == null) return null;
  const full = SECTION_KEYS.every((k) => obj(o[k]));
  if (!full && !(Array.isArray(o.row) && num(obj(o.live)?.total) != null && !SECTION_KEYS.some((k) => k !== "live" && k in o))) return null;
  const section = (k: SectionKey): BoardSection => {
    const s = obj(o[k]) ?? {};
    const items = parseGames(s.items);
    const groups = list(s.groups).flatMap((g) => {
      const q = obj(g);
      const key = str(q?.key);
      const count = num(q?.count);
      return q && key && count ? [{ key, label: str(q.label) ?? key.toUpperCase(), count }] : [];
    });
    const total = num(s.total) ?? items.length;
    if (k === "replays") {
      const folded = new Set(groups.map((g) => g.key));
      const rest = total - groups.reduce((n, g) => n + g.count, 0) - items.filter((g) => !g.leagueKey || !folded.has(g.leagueKey)).length;
      if (rest > 0) groups.push({ key: REST, label: "Replays", count: rest });
    }
    return { total, items, groups };
  };
  return { full, now, updatedAt: num(o.updatedAt) ?? now, partial: o.partial === true, row: parseGames(o.row), sections: { live: section("live"), later: section("later"), week: section("week"), replays: section("replays") } };
}

export const boardEmpty = (b: Board): boolean => !b.row.length && SECTION_KEYS.every((k) => !b.sections[k].items.length && !b.sections[k].total);

// ---------- which screens to show ----------
/** board = the new row and page; legacy = today's rows and pages; unknown = not answered yet: neither, so nothing swaps. */
export type BoardMode = "unknown" | "board" | "legacy";
export type Outcome = "ok" | "missing" | "refused" | "failed";
export const outcomeOf = (status: number, usable = true): Outcome => (status === 200 ? (usable ? "ok" : "failed") : status === 404 ? "missing" : status === 401 || status === 403 ? "refused" : "failed");

/**
 * Old server (404) or a person without live TV (401 / 403): today's screens. No answer yet: what this device saw last time decides
 * (an old server's screens are as quick as before), else wait. Failed before any answer: a 500 is this route's own failure, so the
 * new screens say so; a dead network says nothing about the server, so only a device that has seen the board shows its error.
 */
export function boardMode(s: { hasBoard: boolean; outcome: Outcome | null; status: number; remembered: boolean | null }): BoardMode {
  if (s.outcome === "missing" || s.outcome === "refused") return "legacy";
  if (s.hasBoard) return "board";
  if (s.outcome === "failed") return s.status === 500 || s.status === 200 || s.remembered === true ? "board" : "legacy";
  return s.remembered === false ? "legacy" : "unknown";
}

// ---------- when to ask ----------
export const POLL_MS = 60_000;
/** After a kick-off, so the server's own clock has passed it too. */
const START_SLACK_MS = 2_000;
const MIN_GAP_MS = 5_000;

/** Milliseconds from now to the next request: 60 s after the last one, or just after the next start if that is sooner. */
export function nextAskIn(o: { now: number; lastAsk: number; board: Board | null; failures: number }): number {
  let at = o.lastAsk + POLL_MS;
  if (o.failures > 0 && !o.board) at = o.lastAsk + Math.min(POLL_MS, MIN_GAP_MS * 2 ** Math.min(o.failures - 1, 8));
  if (o.board && !o.failures) {
    const next = nextStart(o.board, o.lastAsk / 1000);
    if (next != null) at = Math.min(at, Math.max(next * 1000 + START_SLACK_MS, o.lastAsk + MIN_GAP_MS));
  }
  return Math.max(0, at - o.now);
}
/** The first start after `afterS` among everything on the board (replays too: they begin as well). */
export function nextStart(b: Board, afterS: number): number | null {
  let best: number | null = null;
  for (const g of allGames(b)) if (g.start > afterS && (best == null || g.start < best)) best = g.start;
  return best;
}

export interface PollEnv {
  now(): number;
  hidden(): boolean;
  setTimeout(fn: () => void, ms: number): unknown;
  clearTimeout(t: unknown): void;
  onVisible(cb: () => void): () => void;
}
/**
 * One chain of requests while someone is looking: `ask` must settle before the next is planned. Hidden: nothing is asked (a timer
 * that fires unseen does nothing) and coming back asks once. `wait` null = never again (404, 401, 403).
 */
export function startBoardPoll(ask: () => Promise<unknown>, wait: () => number | null, env: PollEnv): { stop(): void; replan(): void } {
  let timer: unknown = null;
  let stopped = false;
  let busy = false;
  const clear = () => {
    if (timer != null) env.clearTimeout(timer);
    timer = null;
  };
  const plan = () => {
    clear();
    if (stopped || busy) return;
    const ms = wait();
    if (ms == null) return;
    timer = env.setTimeout(() => {
      timer = null;
      if (!env.hidden()) run();
    }, ms);
  };
  const run = () => {
    if (stopped || busy) return;
    clear();
    busy = true;
    void ask().catch(() => undefined).then(() => {
      busy = false;
      plan();
    });
  };
  const off = env.onVisible(() => {
    const ms = wait();
    if (ms == null) return;
    // asked a moment ago (a quick look at another tab): that answer is the return's answer
    if (ms > POLL_MS - MIN_GAP_MS) plan();
    else run();
  });
  plan();
  return {
    stop() {
      stopped = true;
      clear();
      off();
    },
    replan: plan,
  };
}

// ---------- a game now ----------
export const allGames = (b: Board): BoardGame[] => [...b.row, ...SECTION_KEYS.flatMap((k) => b.sections[k].items)];

/** On now: the server says so, or its start has passed since the last answer. */
export const isOn = (g: BoardGame, nowS: number): boolean => !g.gone && (g.state === "live" || (g.start <= nowS && nowS < g.stop));
/** A finished game that can be played from its start (catch-up): it is not on any channel now. */
export const isFull = (g: BoardGame): boolean => g.state === "replay" && g.note === "Full game";
/** On, but only by our clock or an unconfirmed listing: "On now". */
export const isSure = (g: BoardGame): boolean => g.state === "live" && g.sure;
/** Finished as far as this device can tell. A live game is only dropped by our clock when the list is old: games run over. */
export const isOver = (g: BoardGame, nowS: number, ageS: number): boolean => !isFull(g) && nowS >= g.stop && (g.state !== "live" || ageS > OLD_S);
export const canWatch = (g: BoardGame, nowS: number): boolean => (isFull(g) ? !g.gone && !!fromStart(g, nowS) : isOn(g, nowS) && g.channels.length > 0);

/** The same game from the newest answer, wherever it is on the board now. */
export const findGame = (b: Board, key: string): BoardGame | null => allGames(b).find((g) => g.key === key) ?? null;

// ---------- words ----------
export const SECTION_WORD = (k: SectionKey, nowMs: number): string =>
  k === "live" ? "Live now" : k === "later" ? (partAt(nowMs) === "Tonight" ? "Later tonight" : "Later today") : k === "week" ? "This week" : "Replays";

const DAY = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];
const MONTH = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
/** "Today 4:15 pm" / "Sat 6:30 am"; from a week away the date is said too ("Sat 2 Jan 6:30 am"). */
export function dayTime(startS: number, nowMs: number): string {
  const d = new Date(startS * 1000);
  const n = new Date(nowMs);
  if (d.toDateString() === n.toDateString()) return `Today ${clock(startS * 1000)}`;
  const days = Math.round((new Date(d).setHours(0, 0, 0, 0) - new Date(n).setHours(0, 0, 0, 0)) / 86_400_000);
  return `${DAY[d.getDay()]}${days >= 0 && days < 7 ? "" : ` ${d.getDate()} ${MONTH[d.getMonth()]}`} ${clock(startS * 1000)}`;
}
/** Whole minutes to the start, rounded up; null when it is not within the hour. */
export function minutesTo(startS: number, nowMs: number): number | null {
  const s = startS - nowMs / 1000;
  return s > 0 && s <= 3600 ? Math.ceil(s / 60) : null;
}
/** The tag on a game. */
export function tagOf(g: BoardGame, nowMs: number): string {
  if (g.gone) return "No longer listed";
  if (g.state === "replay") return g.note ?? "Replay";
  if (isOn(g, nowMs / 1000)) return isSure(g) ? "Live now" : "On now";
  const m = minutesTo(g.start, nowMs);
  return m != null ? `In ${m} min` : dayTime(g.start, nowMs);
}

const US_LEAGUES = new Set(["nba", "wnba", "nfl", "mlb", "nhl"]);
const TWO_WORDS = /(?:trail blazers|red sox|white sox|blue jays|maple leafs|red wings|blue jackets|golden knights)$/i;
/** What a team is called on a card: the server's short name, else the nickname of a US-league team ("Nuggets"), else its name. */
export function teamLabel(t: BoardTeam, leagueKey: string | null): string {
  if (t.short) return t.short;
  if (!leagueKey || !US_LEAGUES.has(leagueKey)) return t.name;
  const two = TWO_WORDS.exec(t.name);
  if (two) return two[0];
  const w = t.name.split(/\s+/);
  return w.length > 1 ? w[w.length - 1]! : t.name;
}
/** The two sides in the order the title says them ("A at B": away first). Null for a sideless event (a race, golf). */
export function sidesOf(g: Pick<BoardGame, "title" | "home" | "away">): [BoardTeam, BoardTeam] | null {
  if (!g.home || !g.away) return null;
  return g.title.toLowerCase().startsWith(g.away.name.toLowerCase()) ? [g.away, g.home] : [g.home, g.away];
}
/** The title with short names, when it is exactly the two sides; any other title is left as sent. */
export function shortTitle(g: BoardGame): string {
  const s = sidesOf(g);
  if (!s) return g.title;
  const word = ["v", "at"].find((w) => g.title === `${s[0].name} ${w} ${s[1].name}`);
  if (!word) return g.title;
  return `${teamLabel(s[0], g.leagueKey)} ${word} ${teamLabel(s[1], g.leagueKey)}`;
}
export const initials = (name: string): string => {
  const w = name.replace(/[^\p{L}\p{N}\s]/gu, "").split(/\s+/).filter(Boolean);
  return (w.length > 1 ? w.slice(0, 3).map((x) => x[0]).join("") : (w[0] ?? "?").slice(0, 3)).toUpperCase();
};

/** The best channel's name when it reads as one ("Sky Sport 1"); null for an event's or a team's own feed, named after the game. */
export function channelLabel(g: BoardGame): string | null {
  const c = g.channels[0];
  if (!c || c.event) return null;
  const low = c.name.toLowerCase();
  if ([g.home, g.away].some((t) => t && low.includes(teamLabel(t, g.leagueKey).toLowerCase()))) return null;
  const n = plainName(c.name);
  return n && n.length <= 28 && !n.includes("·") ? n : null;
}
const what = (g: BoardGame): string | null => g.stage ?? g.league;
/** The line under a title on the Sport page. */
export function subLine(g: BoardGame, nowMs: number): string {
  const at = clock(g.start * 1000);
  const ch = channelLabel(g);
  let bits: (string | null)[];
  if (g.gone) bits = [what(g), "no longer listed"];
  else if (isFull(g)) bits = [g.note, dayTime(g.start, nowMs), g.channels.length ? "result hidden" : "not available to watch"];
  else if (g.state === "replay") bits = g.start > nowMs / 1000 ? [g.note ?? "Replay", dayTime(g.start, nowMs), ch] : [g.note ?? "Replay", ch ?? "result hidden"];
  else if (isOn(g, nowMs / 1000)) bits = [what(g), nowMs / 1000 - g.start < 60 ? "just started" : isSure(g) ? `started ${at}` : `on now, since ${at}`];
  else {
    const m = minutesTo(g.start, nowMs);
    const today = new Date(g.start * 1000).toDateString() === new Date(nowMs).toDateString();
    bits = [what(g), m != null ? `${at}, in ${m} min` : today ? at : dayTime(g.start, nowMs), g.channels.length ? (m == null && !today ? ch : null) : "no channel yet"];
  }
  return bits.filter(Boolean).join(" · ");
}

export const OLD_S = 600;
/** How old the list is, in seconds: the server's own age when it answered, plus the time since. Never this device's clock against the server's. */
export const ageOf = (b: Board, receivedAt: number, nowMs: number): number => Math.max(0, b.now - b.updatedAt) + Math.max(0, (nowMs - receivedAt) / 1000);
const plural = (n: number, w: string) => `${n} ${w}${n === 1 ? "" : "s"}`;
const ago = (s: number): string => (s < 60 ? "just now" : s < 3600 ? `${Math.floor(s / 60)} min ago` : s < 86_400 ? `${plural(Math.floor(s / 3600), "hour")} ago` : `${plural(Math.floor(s / 86_400), "day")} ago`);
/** "12 games on now · updated 1 min ago"; once the list is over 10 min old, only its age: the count may be wrong. */
export function freshness(liveNow: number, ageS: number): string {
  if (ageS > OLD_S) return `Last updated ${ago(ageS)}`;
  return `${liveNow ? `${plural(liveNow, "game")} on now` : "No games on now"} · updated ${ago(ageS)}`;
}
/** "NBA: 10 more games on". `shown` = the league's games already in the list above. */
export function groupText(g: BoardGroup, shown: number, k: SectionKey): string {
  const n = Math.max(1, g.count - shown);
  if (g.key === REST) return `${n} more replay${n === 1 ? "" : "s"}`;
  return `${g.label}: ${n} more ${k === "replays" ? "replay" : "game"}${n === 1 ? "" : "s"}${k === "live" ? " on" : ""}`;
}
export const nextLine = (g: BoardGame, nowMs: number): string => {
  const w = dayTime(g.start, nowMs);
  return `Your next game is ${w.startsWith("Today") ? w.replace("Today", "today at") : w}.`;
};
/** What an empty section says; null = the section is left out. */
export function emptyText(k: SectionKey, b: Board, nowMs: number): string | null {
  if (k !== "live" && k !== "later") return null;
  const next = [...b.row, ...b.sections.later.items, ...b.sections.week.items].filter((g) => g.yours && g.start > nowMs / 1000).sort((x, y) => x.start - y.start)[0];
  const lead = k === "live" ? "No games on right now." : partAt(nowMs) === "Tonight" ? "Nothing else tonight." : "Nothing else today.";
  return next ? `${lead} ${nextLine(next, nowMs)}` : lead;
}

/** The button on a game: what it does decides the word. Null = nothing to press on the row (the row itself opens the sheet). */
export type GameAct = "watch" | "remind" | null;
export function actOf(g: BoardGame, nowS: number): GameAct {
  if (g.gone) return null;
  if (canWatch(g, nowS)) return "watch";
  if (g.state === "replay" || g.start <= nowS) return null;
  return canRemind(g) ? "remind" : null;
}
export const canRemind = (g: BoardGame): boolean => !!(g.fid || g.matchId || (g.eventKey && g.channels.length));

// ---------- layout and holding still ----------
export interface Slot {
  /** A section, or "live|nba" for a league's opened list. */
  section: string;
  /** Game keys, and "group:nba" where a folded league's line stands. */
  keys: string[];
}
export const GROUP = "group:";
export const rowKeys = (b: Board, nowMs: number, ageS: number): string[] => b.row.filter((g) => !isOver(g, nowMs / 1000, ageS)).map((g) => g.key);

/** The page's games by section. A game whose start has passed since the last answer moves to Live now by itself. */
export function pageSlots(b: Board, nowMs: number, ageS: number): Slot[] {
  const nowS = nowMs / 1000;
  const out: Record<SectionKey, string[]> = { live: [], later: [], week: [], replays: [] };
  for (const k of SECTION_KEYS)
    for (const g of b.sections[k].items) {
      if (isOver(g, nowS, ageS)) continue;
      out[k !== "replays" && k !== "live" && isOn(g, nowS) ? "live" : k].push(g.key);
    }
  // A folded league's line stands right after the last of its games that is shown
  for (const k of SECTION_KEYS)
    for (const g of b.sections[k].groups) {
      const mine = new Set(b.sections[k].items.filter((x) => x.leagueKey === g.key).map((x) => x.key));
      const at = Math.max(-1, ...out[k].map((x, i) => (mine.has(x) ? i : -1)));
      out[k].splice(at < 0 ? out[k].length : at + 1, 0, GROUP + g.key);
    }
  return SECTION_KEYS.map((section) => ({ section, keys: out[section] }));
}
/** Games on now: the server's total, plus those our clock has started and minus those it has ended since. */
export function liveCount(b: Board, nowMs: number, ageS: number): number {
  const nowS = nowMs / 1000;
  const games = new Map([...b.row, ...b.sections.live.items, ...b.sections.later.items, ...b.sections.week.items].map((g) => [g.key, g]));
  const begun = [...games.values()].filter((g) => g.state !== "live" && isOn(g, nowS)).length;
  const ended = [...games.values()].filter((g) => g.state === "live" && isOver(g, nowS, ageS)).length;
  return Math.max(0, b.sections.live.total + begun - ended);
}
export const sameSlots = (a: readonly Slot[], b: readonly Slot[]): boolean => a.length === b.length && a.every((s, i) => s.section === b[i]!.section && s.keys.length === b[i]!.keys.length && s.keys.every((k, j) => k === b[i]!.keys[j]));

/** How long after the last touch or scroll a finger still counts as being there. */
export const TOUCH_SETTLE_MS = 1500;
/** A keyboard focus nobody has moved for this long no longer holds the order (a screen left open must not freeze). */
export const FOCUS_IDLE_MS = 5 * 60_000;
/** Whether the order must stay as it is. */
export function shouldHold(o: { sheet: boolean; keyFocus: boolean; pointerDown: boolean; lastTouch: number; lastKey: number; now: number }): boolean {
  if (o.sheet || o.pointerDown || o.now - o.lastTouch < TOUCH_SETTLE_MS) return true;
  return o.keyFocus && o.now - o.lastKey < FOCUS_IDLE_MS;
}
/** The games for a list of keys, newest data first; one that has left the board keeps its place as `gone` while the order is held. */
export function resolve(keys: readonly string[], b: Board, extra: readonly BoardGame[], old: ReadonlyMap<string, BoardGame>): BoardGame[] {
  return keys.flatMap((k) => {
    const g = findGame(b, k) ?? extra.find((x) => x.key === k);
    if (g) return [g];
    const o = old.get(k);
    return o ? [{ ...o, gone: true }] : [];
  });
}

// ---------- to the existing pieces ----------
/** The start of the guide programme behind a game (what a reminder is kept by): sent, else the one in its event key, else the start. */
export function slotStart(g: BoardGame): number {
  if (g.slotStart != null) return g.slotStart;
  const at = Number(/@(\d{9,11})$/.exec(g.eventKey ?? "")?.[1]);
  return at > 0 && Math.abs(at - g.start) <= 3 * 3600 ? at : g.start;
}
/** What Record sends: the guide programme by its exact start, else (no guide row) the game's own times. */
export const recordAsk = (g: BoardGame): { start: number; own: { stop: number; title: string } | null } => (g.slotStart != null ? { start: g.slotStart, own: null } : { start: g.start, own: { stop: g.stop, title: g.title } });
/** Can the best channel play this from the start? Only when the server says so: on now with `startOver`, or a finished "Full game". */
export function fromStart(g: BoardGame, nowS: number): { channel: BoardChannel; start: number; stop: number } | null {
  const c = g.channels[0];
  if (!c || g.slotStart == null || !(isFull(g) || (g.state !== "replay" && isOn(g, nowS) && g.startOver))) return null;
  const start = g.slotStart;
  const stop = g.slotStop ?? g.stop;
  return start < nowS && stop > start ? { channel: c, start, stop } : null;
}
/** The player's address for that, with no score shown on the way in. */
export function fromStartPath(g: BoardGame, nowS: number): string | null {
  const s = fromStart(g, nowS);
  if (!s) return null;
  const alternates = g.channels.filter((c) => c.id !== s.channel.id).map((c) => ({ id: c.id, name: c.name }));
  return `${targetPath({ channel: s.channel.id, start: s.start, stop: s.stop })}&t=${encodeURIComponent(g.title)}${liveExtrasQuery({ nospoil: true, matchId: g.matchId ?? g.fid, alternates })}`;
}
/** The live player's extras: the same ones today's tiles send, with the match id and the other channels. */
export function playExtras(g: BoardGame, via: string, nowS: number): LiveExtras {
  const s = via === g.channels[0]?.id ? fromStart(g, nowS) : null;
  return {
    kickoff: s ? { start: s.start, stop: s.stop } : null,
    startsAt: null,
    eventKey: g.eventKey,
    matchId: g.state === "replay" ? null : g.matchId,
    replay: g.state === "replay",
    alternates: g.channels.filter((c) => c.id !== via).map((c) => ({ id: c.id, name: c.name })),
  };
}
/** What the reminder store takes. `key` is the event key (the server's), not the board's own key. */
export const toUpEvent = (g: BoardGame): UpEvent => ({
  key: g.eventKey ?? "",
  title: g.title,
  league: g.league,
  start: slotStart(g),
  stop: g.slotStop ?? g.stop,
  startsAt: g.start,
  favourite: g.yours,
  fid: g.fid,
  kind: null,
  channels: g.channels.length ? g.channels : [{ id: "", name: "", num: null, logo: null, quality: null }],
  art: null,
  recordable: g.recordable,
  recordingId: g.recordingId,
  reminderId: g.reminderId,
});
/** The sport under the name "Not interested" is saved by, or null when it is not one the settings screen can undo. */
export function muteSport(g: Pick<BoardGame, "sportName">): string | null {
  const v = g.sportName?.toLowerCase();
  return v && SPORTS.some((x) => x.value === v) ? v : null;
}
