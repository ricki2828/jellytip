// Cricket full scorecard and NFL / basketball box score (TV: JellytipFullScorecard.kt, JellytipBoxScore.kt, SportGameState.kt
// SportParse.fullCard / boxScore and GameStateLogic.released*). Pure parse + release rules; tested in web/test/sportSheets.test.ts.

type Rec = Record<string, unknown>;
const rec = (v: unknown): Rec | null => (v && typeof v === "object" && !Array.isArray(v) ? (v as Rec) : null);
const recs = (v: unknown): Rec[] => (Array.isArray(v) ? v.flatMap((x) => (rec(x) ? [rec(x)!] : [])) : []);
/** A display string: a non-blank string, or a finite number (whole numbers without a decimal point). */
const text = (v: unknown): string | null =>
  typeof v === "string" ? (v.trim() ? v : null) : typeof v === "number" && isFinite(v) ? String(v) : null;
/** A decimal with a fixed number of places (strike rate 1, economy 2), whatever the server's rounding; null for a missing / non-finite value. */
const fixed = (v: unknown, places: number): string | null => (typeof v === "number" && isFinite(v) ? v.toFixed(places) : null);
const strs = (v: unknown): string[] => (Array.isArray(v) ? v.map((x) => text(x) ?? "") : []);
const sideOf = (v: unknown): "home" | "away" | null => (v === "home" || v === "away" ? v : null);

// ---------- cricket full scorecard ----------

export interface FullBat { name: string; out: string; runs: string | null; balls: string | null; fours: string | null; sixes: string | null; sr: string | null; atCrease: boolean }
export interface FullBowl { name: string; overs: string | null; maidens: string | null; runs: string | null; wickets: string | null; econ: string | null }
export interface FullFow { wicket: number | null; runs: string | null; overs: string | null; name: string | null }
export interface FullInnings {
  n: number;
  title: string;
  abbr: string | null;
  score: string | null;
  overs: string | null;
  result: string | null;
  target: string | null;
  current: boolean;
  batting: FullBat[];
  didNotBat: string[];
  /** "10 (b 5, lb 3, w 1, nb 1)"; null = none sent. */
  extras: string | null;
  fow: FullFow[];
  bowling: FullBowl[];
}
/** Every innings, newest first. */
export interface FullCard { innings: FullInnings[] }

export function parseFullCard(raw: unknown): FullCard | null {
  const innings = recs(rec(raw)?.innings).map((o, idx): FullInnings => {
    const n = typeof o.n === "number" && isFinite(o.n) ? Math.trunc(o.n) : idx + 1;
    const runs = text(o.runs);
    const wk = text(o.wickets);
    const score = text(o.score) ?? (runs ? (wk ? `${runs}/${wk}` : runs) : null);
    const ex = rec(o.extras);
    const parts = ([["b", "byes"], ["lb", "legByes"], ["w", "wides"], ["nb", "noBalls"], ["pen", "penalties"]] as const).flatMap(([l, k]) => {
      const v = text(ex?.[k]);
      return v && v !== "0" ? [`${l} ${v}`] : [];
    });
    const tot = text(ex?.total);
    return {
      n,
      title: text(o.title) ?? text(o.teamName) ?? `Innings ${n}`,
      abbr: text(o.abbr),
      score,
      overs: text(o.overs),
      result: text(o.result),
      target: text(o.target),
      current: o.current === true,
      batting: recs(o.batting).flatMap((b) => {
        const name = text(b.name);
        return name ? [{ name, out: text(b.out) ?? "", runs: text(b.runs), balls: text(b.balls), fours: text(b.fours), sixes: text(b.sixes), sr: fixed(b.sr, 1), atCrease: b.atCrease === true }] : [];
      }),
      didNotBat: Array.isArray(o.didNotBat) ? o.didNotBat.flatMap((x) => text(x) ?? []) : [],
      extras: tot ? (parts.length ? `${tot} (${parts.join(", ")})` : tot) : null,
      fow: recs(o.fow).map((f) => ({ wicket: typeof f.wicket === "number" ? Math.trunc(f.wicket) : null, runs: text(f.runs), overs: text(f.overs), name: text(f.name) })),
      bowling: recs(o.bowling).flatMap((b) => {
        const name = text(b.name);
        return name ? [{ name, overs: text(b.overs), maidens: text(b.maidens), runs: text(b.runs), wickets: text(b.wickets), econ: fixed(b.econ, 2) }] : [];
      }),
    };
  });
  return innings.length ? { innings } : null;
}

/** Tab label: "HOM 198/2" (the short code when the server sent one). */
export const fullTabLabel = (i: FullInnings): string => [i.abbr ?? i.title, i.score].filter(Boolean).join(" ");

/** The selected tab as an index, keyed by the innings number so a new innings arriving does not move the selection; none/unknown = the newest. */
export function fullTabIndex(card: FullCard | null, n: number | null | undefined): number {
  const i = card?.innings.findIndex((x) => x.n === n) ?? -1;
  return i >= 0 ? i : 0;
}

/** Left / Right on the tabs: stops at the ends (no wrap, so the viewer always knows where they are). */
export const stepTab = (tab: number, delta: number, size: number): number => (size <= 0 ? 0 : Math.min(size - 1, Math.max(0, tab + delta)));

// ---------- NFL / basketball box score ----------

export interface BoxRow { name: string; pos: string | null; stats: string[]; total: boolean }
export interface BoxSection { title: string; labels: string[]; rows: BoxRow[] }
export interface BoxTeam { side: "home" | "away"; name: string | null; abbr: string | null; sections: BoxSection[]; dnp: string[] }
export interface BoxCompare { label: string; home: string; away: string }
export interface BoxTab { key: string; label: string }
export interface BoxScore {
  kind: "nfl" | "basketball";
  compare: BoxCompare[];
  teams: BoxTeam[];
}

/** NFL: "Team stats" first (when the server sent it), then away, home. Basketball: the two teams. */
export function boxTabs(b: BoxScore): BoxTab[] {
  return [...(b.compare.length ? [{ key: "compare", label: "Team stats" }] : []), ...b.teams.map((t) => ({ key: t.side, label: t.abbr ?? t.name ?? t.side }))];
}

export function parseBoxScore(raw: unknown): BoxScore | null {
  const b = rec(raw);
  const kind = b?.kind;
  if (!b || (kind !== "nfl" && kind !== "basketball")) return null;
  const teams = recs(b.teams).flatMap((tm): BoxTeam[] => {
    const side = sideOf(tm.team);
    if (!side) return [];
    const sections = recs(tm.sections).flatMap((sec): BoxSection[] => {
      const labels = strs(sec.labels);
      const rows = recs(sec.rows).flatMap((r): BoxRow[] => {
        const name = text(r.name);
        return name ? [{ name, pos: text(r.pos), stats: strs(r.stats), total: r.total === true }] : [];
      });
      return rows.length && labels.length ? [{ title: text(sec.title) ?? "", labels, rows }] : [];
    });
    return sections.length ? [{ side, name: text(tm.name), abbr: text(tm.abbr), sections, dnp: strs(tm.dnp).filter(Boolean) }] : [];
  });
  if (!teams.length) return null;
  const compare = recs(b.compare).flatMap((c): BoxCompare[] => {
    const label = text(c.label);
    const home = text(c.home);
    const away = text(c.away);
    return label && home && away ? [{ label, home, away }] : [];
  });
  return { kind, compare, teams };
}

/** The selected box tab as an index, keyed by the tab key so a refresh does not move the selection; none/unknown = the first. */
export function boxTabIndex(b: BoxScore | null, key: string | null | undefined): number {
  const i = b ? boxTabs(b).findIndex((t) => t.key === key) : -1;
  return i >= 0 ? i : 0;
}

/** A stat column's minimum width (px) from the longest cell, labels included: "11-18" and "21/31" need more room than "32". */
export function boxColWidth(label: string, values: readonly string[]): number {
  const n = Math.max(label.length, ...values.map((v) => v.length), 0);
  return n >= 6 ? 72 : n >= 5 ? 62 : n >= 4 ? 54 : 46;
}

// ---------- release rules ----------

/**
 * The full scorecard follows the summary scorecard's release exactly: one snapshot-level block (no per-ball stamps), shown only
 * while the released summary card is.
 */
export const releasedFullCard = <C>(full: FullCard | null, card: C | null | undefined): FullCard | null => (card ? full : null);

/** The box score rides in the released snapshot like the full scorecard and is hidden in a replay or while a spoiler notice is up. */
export const releasedBoxScore = (box: BoxScore | null, replay: boolean, spoilerNotice: boolean): BoxScore | null => (replay || spoilerNotice ? null : box);

/** No box score once the game is over (TV: the companion drops it when the snapshot's status is "post"). */
export const boxScoreAtStatus = (box: BoxScore | null, status: string | null | undefined): BoxScore | null => (status === "post" ? null : box);

export type SheetKind = "cricket" | "box" | "none";
/** The sheet to offer: the cricket full card wins (the two never arrive together), then the box score. */
export const sheetKind = (card: FullCard | null, box: BoxScore | null): SheetKind => (card ? "cricket" : box ? "box" : "none");

/**
 * What the drawer offers, given the revealed answer. `replay`: not watching live (a recording / replay). The spoiler notice is the
 * drawer's own "would spoil this recording" state, which shows no body at all, so it never reaches here.
 */
export function sheetFor(d: { fullCard: FullCard | null; boxScore: BoxScore | null; scorecard: unknown; status: string | null }, replay: boolean): { kind: SheetKind; card: FullCard | null; box: BoxScore | null } {
  if (replay) return { kind: "none", card: null, box: null };
  const card = releasedFullCard(d.fullCard, d.scorecard);
  const box = boxScoreAtStatus(releasedBoxScore(d.boxScore, false, false), d.status);
  return { kind: sheetKind(card, box), card, box };
}
