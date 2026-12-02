// "Tonight" timeline row on Home (pure; tested in test/tonightTimeline.test.ts). Contract: jellytip-tonight-timeline-server-report.md.
// Server text (titles, timeNote) is rendered as text only. Times are shown in the BROWSER's zone.

export interface GameSlot {
  kind: "game";
  title: string;
  startsAt: number | null;
  endsAtApprox: number | null;
  channelRef: string | null;
  /** The server's own words about the time ("Kick-off 7:45 pm", "Guide says 7:40 pm (times can move)"): shown as given. */
  timeNote: string | null;
  timeSource: "fixture" | "guide" | null;
  inProgress: boolean;
  /** Read defensively: opens the match info sheet when the server sends one. */
  matchId: string | null;
}
export interface FilmSlot {
  kind: "film" | "episode";
  itemId: string;
  title: string;
  year: number | null;
  runtimeMin: number | null;
  startsAtSuggested: number | null;
  endsBy: number | null;
}
export interface Timeline {
  tonight: string;
  bedtime: string;
  empty: boolean;
  games: GameSlot[];
  /** ALTERNATIVES (either fits), not a sequence. */
  films: FilmSlot[];
}

/** ok = a timeline; missing = 404/501 (no row, no error); refused = 400/403 (no row, no retry); error = 503/network (no row, quiet retry); signedout = 401. */
export type TimelineReply = { kind: "ok"; t: Timeline } | { kind: "missing" } | { kind: "error"; status: number } | { kind: "signedout" } | { kind: "refused"; status: number };

const str = (v: unknown): string => (typeof v === "string" ? v : "");
const ms = (v: unknown): number | null => {
  if (typeof v !== "string" || !v) return null;
  const t = Date.parse(v);
  return Number.isFinite(t) ? t : null;
};
const nz = (v: unknown): number | null => (typeof v === "number" && Number.isFinite(v) && v >= 0 ? v : null);

export function parseTimeline(status: number, data: unknown): TimelineReply {
  if (status === 401) return { kind: "signedout" };
  if (status === 404 || status === 501) return { kind: "missing" };
  // 400 (bad tz) / 403 (no identity, not allowed) are permanent for this mount: no retry, and not remembered (the next visit asks again)
  if (status === 400 || status === 403) return { kind: "refused", status };
  const o = data as Record<string, unknown> | null;
  if (status !== 200 || !o || typeof o !== "object" || !Array.isArray(o.slots)) return { kind: "error", status };
  const games: GameSlot[] = [];
  const films: FilmSlot[] = [];
  for (const raw of o.slots) {
    const s = raw as Record<string, unknown> | null;
    if (!s || typeof s !== "object" || !str(s.title)) continue;
    if (s.kind === "game") {
      games.push({
        kind: "game",
        title: str(s.title),
        startsAt: ms(s.startsAt),
        endsAtApprox: ms(s.endsAtApprox),
        channelRef: str(s.channelRef) || null,
        timeNote: str(s.timeNote).trim() || null,
        timeSource: s.timeSource === "fixture" ? "fixture" : s.timeSource === "guide" ? "guide" : null,
        inProgress: s.inProgress === true,
        matchId: str(s.matchId) || null,
      });
    } else if ((s.kind === "film" || s.kind === "episode") && str(s.itemId)) {
      films.push({ kind: s.kind, itemId: str(s.itemId), title: str(s.title), year: nz(s.year), runtimeMin: nz(s.runtimeMin), startsAtSuggested: ms(s.startsAtSuggested), endsBy: ms(s.endsBy) });
    }
  }
  return { kind: "ok", t: { tonight: str(o.tonight), bedtime: str(o.bedtime), empty: o.empty === true || games.length + films.length === 0, games, films } };
}

// ---------- words (the TV reuses these exactly) ----------
export const S = { title: "Tonight", onNow: "On now", then: "Then:", or: "or" } as const;

/** "7:40 pm" in the browser's own zone. */
export function clock(t: number): string {
  const d = new Date(t);
  const h = d.getHours();
  return `${h % 12 === 0 ? 12 : h % 12}:${String(d.getMinutes()).padStart(2, "0")} ${h < 12 ? "am" : "pm"}`;
}
/** "1 h 52 m", "2 h", "45 m". */
export function runtimeText(min: number): string {
  const h = Math.floor(min / 60);
  const m = Math.round(min % 60);
  return h && m ? `${h} h ${m} m` : h ? `${h} h` : `${m} m`;
}

/** Where a game is said to start: "On now" when in progress, else the server's note as given, else the time itself. */
export function gameWhen(g: GameSlot, zone = true): string | null {
  if (g.inProgress) return S.onNow;
  if (g.timeNote) return g.timeNote;
  // No known browser zone: never print a client-computed clock (it could be in a different zone from the server's note)
  return zone && g.startsAt != null ? `at ${clock(g.startsAt)}` : null;
}

export type Chip = { key: string; kind: "game"; text: string; game: GameSlot } | { key: string; kind: "film"; text: string; film: FilmSlot } | { key: string; kind: "or"; text: string };

/** `zone` false (the browser reports no IANA zone): the server's timeNote only, no client-computed clock. Chips in order: the game(s) with their time, then each film alternative ("Then: <film> · 1 h 52 m · ends by 10:40 pm") with "or" between. */
export function chips(t: Timeline, zone = true): Chip[] {
  const out: Chip[] = [];
  t.games.forEach((g, i) => {
    const w = gameWhen(g, zone);
    out.push({ key: `g${i}`, kind: "game", text: w ? `${g.title} · ${w}` : g.title, game: g });
  });
  t.films.forEach((f, i) => {
    if (i > 0) out.push({ key: `o${i}`, kind: "or", text: S.or });
    const bits = [f.title + (f.year ? ` (${f.year})` : ""), f.runtimeMin != null ? runtimeText(f.runtimeMin) : null, zone && f.endsBy != null ? `ends by ${clock(f.endsBy)}` : null].filter(Boolean);
    out.push({ key: `f${i}`, kind: "film", text: `${S.then} ${bits.join(" · ")}`, film: f });
  });
  return out;
}
/** The row shows only with something in it. */
export const showRow = (r: TimelineReply | null): r is { kind: "ok"; t: Timeline } => r?.kind === "ok" && !r.t.empty && chips(r.t).length > 0;

// ---------- staleness (no polling: the caller sets ONE timeout at nextChange) ----------
const GAME_MAX_MS = 3 * 3600_000; // a game with no better end is shown for 3 h after it starts
export const STALE_ASK_MS = 10 * 60_000; // re-ask on becoming visible again when the answer is older than this

const maxOf = (xs: (number | null)[]): number | null => {
  const k = xs.filter((x): x is number => x != null);
  return k.length ? Math.max(...k) : null;
};
/** When a game's chip is over: max(endsAtApprox, startsAt + 3 h). */
export const gameEnd = (g: GameSlot): number | null => maxOf([g.endsAtApprox, g.startsAt != null ? g.startsAt + GAME_MAX_MS : null]);
/** When a film's chip is over: endsBy, else (no end given) suggested start + 3 h. */
export const filmEnd = (f: FilmSlot): number | null => f.endsBy ?? (f.startsAtSuggested != null ? f.startsAtSuggested + GAME_MAX_MS : null);

/** The whole row is over once every slot's time has passed: now > max(endsBy, endsAtApprox, startsAt + 3 h). No times at all = never by time. */
export function rowExpired(now: number, t: Pick<Timeline, "games" | "films">): boolean {
  const end = maxOf([...t.games.map(gameEnd), ...t.films.map(filmEnd)]);
  return end != null && now > end;
}

/** What to show at `now`: chips whose own time passed drop out; a game that has started reads "On now" even when the server's flag is old; null when nothing is left. */
export function liveAt(now: number, t: Timeline): Timeline | null {
  if (rowExpired(now, t)) return null;
  const games = t.games
    .filter((g) => (gameEnd(g) ?? Infinity) >= now)
    .map((g) => (g.startsAt != null && now >= g.startsAt && !g.inProgress ? { ...g, inProgress: true } : g));
  const films = t.films.filter((f) => (filmEnd(f) ?? Infinity) >= now);
  const r = { ...t, games, films };
  return r.empty || games.length + films.length === 0 ? null : r;
}

/** The next moment the picture changes (a game starts, a chip ends); null = nothing more by time. Always > now. */
export function nextChange(now: number, t: Timeline): number | null {
  const times = [...t.games.flatMap((g) => [g.startsAt, gameEnd(g)]), ...t.films.map(filmEnd)].filter((x): x is number => x != null && x >= now);
  return times.length ? Math.min(...times) : null;
}

// ---------- opening ----------
/** A game opens its match info (when the server names the match) else Game Centre: never a player, never a stream. A film opens its details page. */
export type Target = { kind: "matchinfo"; id: string } | { kind: "games" } | { kind: "item"; id: string };
export const openTarget = (c: Chip): Target | null => (c.kind === "game" ? (c.game.matchId ? { kind: "matchinfo", id: c.game.matchId } : { kind: "games" }) : c.kind === "film" ? { kind: "item", id: c.film.itemId } : null);

// ---------- freshness ----------
export const FRESH_MS = 60_000; // the server caches 60 s too
export const MISSING_MS = 5 * 60_000; // a remembered 404
export const RETRY_TRIES = 5; // bounded quiet retries after a failure
