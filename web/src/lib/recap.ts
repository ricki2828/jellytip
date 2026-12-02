// "Your month on Jellytip" (pure; tested in test/recap.test.ts). Contract: jellytip-recap-server-report.md. Nothing here is
// an exact claim the server did not make: hours are always "about", titles are sender-free but still rendered as text only.

export interface Recap {
  month: string;
  partial: boolean;
  enough: boolean;
  capped: boolean;
  laterRewatchesMissing: boolean;
  titles: number;
  minTitles: number;
  films: number;
  episodes: number;
  shows: number;
  hoursText: string;
  topShow: { title: string; episodes: number; itemId: string | null; tmdbId: number | null } | null;
  topDirector: { name: string; films: number } | null;
  topGenre: { name: string; titles: number } | null;
  thumbs: { up: number; down: number };
  journeysFinished: number;
  favourite: { media: "movie" | "series"; title: string; year: number | null; tmdbId: number | null; itemId: string | null; reason: "thumbsUp" | "topRated" | null } | null;
}

/** ok = a recap (maybe "not enough"); missing = the server has no such route (404/501): nothing is shown, no error;
 *  error = could not load (503, network): LoadError with Try again, never cached; signedout = 401. */
export type RecapReply = { kind: "ok"; recap: Recap } | { kind: "missing" } | { kind: "error"; status: number } | { kind: "signedout" };

const str = (v: unknown): string => (typeof v === "string" ? v : "");
const n = (v: unknown): number => (typeof v === "number" && Number.isFinite(v) && v >= 0 ? v : 0);
const idOf = (v: unknown): string | null => (typeof v === "string" && v ? v : null);
const tm = (v: unknown): number | null => (typeof v === "number" && Number.isInteger(v) && v > 0 ? v : null);

export function parseRecap(status: number, data: unknown): RecapReply {
  if (status === 401) return { kind: "signedout" };
  if (status === 404 || status === 501) return { kind: "missing" };
  const o = data as Record<string, unknown> | null;
  if (status !== 200 || !o || typeof o !== "object" || !/^\d{4}-\d{2}$/.test(str(o.month))) return { kind: "error", status };
  const ts = o.topShow as Record<string, unknown> | null | undefined;
  const td = o.topDirector as Record<string, unknown> | null | undefined;
  const tg = o.topGenre as Record<string, unknown> | null | undefined;
  const fv = o.favourite as Record<string, unknown> | null | undefined;
  const th = (o.thumbs as Record<string, unknown> | null) ?? {};
  const recap: Recap = {
    month: str(o.month),
    partial: o.partial === true,
    enough: o.enough === true,
    capped: o.capped === true,
    laterRewatchesMissing: o.laterRewatchesMissing === true,
    titles: n(o.titles),
    minTitles: n(o.minTitles) || 3,
    films: n(o.films),
    episodes: n(o.episodes),
    shows: n(o.shows),
    hoursText: str(o.hoursText),
    topShow: ts && str(ts.title) ? { title: str(ts.title), episodes: n(ts.episodes), itemId: idOf(ts.itemId), tmdbId: tm(ts.tmdbId) } : null,
    topDirector: td && str(td.name) ? { name: str(td.name), films: n(td.films) } : null,
    topGenre: tg && str(tg.name) ? { name: str(tg.name), titles: n(tg.titles) } : null,
    thumbs: { up: n(th.up), down: n(th.down) },
    journeysFinished: n(o.journeysFinished),
    favourite:
      fv && str(fv.title)
        ? { media: fv.media === "series" ? "series" : "movie", title: str(fv.title), year: typeof fv.year === "number" ? fv.year : null, tmdbId: tm(fv.tmdbId), itemId: idOf(fv.itemId), reason: fv.reason === "thumbsUp" ? "thumbsUp" : fv.reason === "topRated" ? "topRated" : null }
        : null,
  };
  return { kind: "ok", recap };
}

// ---------- months ----------
export const FIRST_MONTH = "2020-01"; // the earliest month the server allows
export const monthOf = (d: Date): string => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`;
export function prevMonth(m: string): string {
  const [y, mo] = m.split("-").map(Number);
  return mo === 1 ? `${y - 1}-12` : `${y}-${String(mo - 1).padStart(2, "0")}`;
}
const NAMES = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"];
export const monthName = (m: string): string => NAMES[Number(m.slice(5, 7)) - 1] ?? m;
export const monthLabel = (m: string): string => `${monthName(m)} ${m.slice(0, 4)}`;
/** Newest first: this month back to what the server allows. */
export function monthOptions(now: Date): string[] {
  const out: string[] = [];
  for (let m = monthOf(now); m >= FIRST_MONTH; m = prevMonth(m)) out.push(m);
  return out;
}
/** The browser's own zone, sent as `tz`. */
export const deviceZone = (): string => {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || "";
  } catch {
    return "";
  }
};

// ---------- the Home card ----------
export const CARD_DAYS = 7;
export const cardMonth = (now: Date): string | null => (now.getDate() <= CARD_DAYS ? prevMonth(monthOf(now)) : null);
export const cardTitle = (m: string): string => `Your ${monthName(m)} on Jellytip`;
/** Quiet card: only in the first week, only with enough to say, and not once dismissed for that month. */
export const showCard = (now: Date, r: RecapReply | null, dismissedMonth: string | null): boolean => {
  const m = cardMonth(now);
  return !!m && r?.kind === "ok" && r.recap.enough && r.recap.month === m && dismissedMonth !== m;
};

// ---------- words (the TV reuses these exactly) ----------
export const S = {
  notEnough: "Not enough watched this month to make a recap yet.",
  partial: "So far this month",
  laterRewatches: "Titles you have rewatched since may be missing.",
  capped: "This is a busy month: showing the most recent titles.",
  onceEach: "Each title counts once, at the last time you watched it. Hours are an estimate.",
  loadTitle: "Couldn't load your month",
} as const;

const plural = (c: number, one: string, many: string) => `${c} ${c === 1 ? one : many}`;
/** "about N hours" / "about 1 hour" / "less than an hour": never an exact figure. */
export const hoursLine = (r: Recap): string | null => {
  const t = r.hoursText.trim();
  if (!t) return null;
  return /^(about|less than)\b/i.test(t) ? t : `about ${t}`;
};

export interface Line {
  label: string;
  value: string;
  /** Opens a title's details page. */
  open?: { itemId: string | null; tmdbId: number | null; media: "movie" | "series"; title: string };
}
export function recapLines(r: Recap): Line[] {
  const L: Line[] = [{ label: "Watched", value: `${plural(r.films, "film", "films")} and ${plural(r.episodes, "episode", "episodes")}` }];
  const h = hoursLine(r);
  if (h) L.push({ label: "Time", value: h });
  if (r.topShow) L.push({ label: "Most-watched show", value: `${r.topShow.title} (${plural(r.topShow.episodes, "episode", "episodes")})`, open: { itemId: r.topShow.itemId, tmdbId: r.topShow.tmdbId, media: "series", title: r.topShow.title } });
  if (r.topGenre) L.push({ label: "Top genre", value: r.topGenre.name });
  if (r.topDirector) L.push({ label: "Most-watched director", value: `${r.topDirector.name} (${plural(r.topDirector.films, "film", "films")})` });
  if (r.thumbs.up || r.thumbs.down) L.push({ label: "Your thumbs", value: `${r.thumbs.up} up, ${r.thumbs.down} down` });
  if (r.journeysFinished) L.push({ label: "Journeys finished", value: String(r.journeysFinished) });
  if (r.favourite) {
    const f = r.favourite;
    const why = f.reason === "thumbsUp" ? "you gave it a thumbs up" : f.reason === "topRated" ? "the best rated of what you watched" : "";
    L.push({ label: "Favourite of the month", value: `${f.title}${f.year ? ` (${f.year})` : ""}${why ? `, ${why}` : ""}`, open: { itemId: f.itemId, tmdbId: f.tmdbId, media: f.media, title: f.title } });
  }
  return L;
}
/** Honesty notes under the numbers, in order. */
export function recapNotes(r: Recap): string[] {
  const out: string[] = [];
  if (r.capped) out.push(S.capped);
  if (r.laterRewatchesMissing) out.push(S.laterRewatches);
  out.push(S.onceEach);
  return out;
}
export const heading = (r: Recap): string => monthLabel(r.month);
/** "So far this month" as its own line under the heading, only for the current month. */
export const partialLine = (r: Recap): string | null => (r.partial ? S.partial : null);
/** The current month says "this month ... yet"; a past month names itself. */
export const notEnoughText = (r: Recap): string => (r.partial ? S.notEnough : `Not enough watched in ${monthName(r.month)} to make a recap.`);

// ---------- opening a title ----------
export type Target = { kind: "library"; id: string } | { kind: "iptv-film"; title: string; tmdbId: number } | { kind: "search"; q: string };
export function openTarget(o: NonNullable<Line["open"]>): Target {
  if (o.itemId) return { kind: "library", id: o.itemId };
  if (o.media === "movie" && o.tmdbId) return { kind: "iptv-film", title: o.title, tmdbId: o.tmdbId };
  return { kind: "search", q: o.title };
}

// ---------- once per person per month ----------
export const dismissKey = (uid: string): string | null => (uid ? `jellytip.recap.dismissed.${uid}` : null);
/** Only the newest dismissed month is kept (older ones can never show again), so the store cannot grow. */
export const readDismissed = (raw: string | null): string | null => (raw && /^\d{4}-\d{2}$/.test(raw) ? raw : null);
