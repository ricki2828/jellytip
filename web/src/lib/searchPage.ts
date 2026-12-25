// The Search page's groups (pure; tested in web/test/searchPage.test.ts). The server sends them ready made (`sections`, `best`,
// `canGet`); an older server, or one with the switch off, doesn't: then the same groups are built here from `results`, `live` and
// `channels`. A later answer for the same words is merged in without moving anything that is already on screen.
import type { Item } from "../api/jellyfin";
import { filterChips, parseChannelHits, parseEntry, parseLiveHits, seasonHint, type Chip, type ChannelHit, type DiscoverHit, type LibHit, type ListHit, type LiveHit, type SearchEntry, type SearchResult } from "./search.ts";
import { clockS } from "./clock.ts";
import { episodeLength, lengthText } from "./epLength.ts";
import { isPre } from "./preGame.ts";
import { fixedLine } from "./searchFix.ts";
import { stateText } from "./getItText.ts";
import type { SearchIntent } from "./searchIntent.ts";
import { matchTier, norm, rankEntries } from "./searchRank.ts";

export type GroupType = "ready" | "live" | "get" | "people" | "more";
export const ORDER: readonly GroupType[] = ["ready", "live", "get", "people", "more"];
export const HEADING: Record<GroupType, string> = { ready: "Ready to watch", live: "Live and upcoming", get: "Get it", people: "People", more: "Collections and lists" };

export interface EpisodeHit {
  source: "library" | "iptv";
  /** The show: a Jellyfin id or an IPTV id. */
  showId: string;
  title: string;
  show: string | null;
  season: number;
  episode: number | null;
  poster: string | null;
  /** "42 min"; null = not known (or an older server). */
  length: string | null;
}
/** `key` is what React and Back know the item by: it never changes once the item is on screen. */
export type PageItem =
  | { t: "title"; key: string; e: SearchEntry }
  | { t: "episode"; key: string; ep: EpisodeHit }
  | { t: "programme"; key: string; h: LiveHit }
  | { t: "channel"; key: string; c: ChannelHit }
  | { t: "person"; key: string; e: SearchEntry }
  | { t: "collection"; key: string; e: SearchEntry }
  | { t: "list"; key: string; l: ListHit };
export type TitleItem = Extract<PageItem, { t: "title" }>;
export interface Group {
  type: GroupType;
  items: PageItem[];
}
export interface Page {
  best: TitleItem | null;
  groups: Group[];
  /** This person may use Get it. */
  canGet: boolean;
  /** "Showing results for ...": the server corrected the words. */
  fixed: string | null;
  /** Filters the server read out of the words, removable. */
  chips: Chip[];
  /** What removing a chip needs (lib/search withoutFilter). */
  text: string;
  filters: SearchResult["filters"];
  untitled: string[];
}

const obj = (v: unknown): Record<string, unknown> | null => (v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : null);
const IPTV_SHOW = /^[A-Za-z0-9_-]{1,40}:s:[A-Za-z0-9_.-]{1,64}$/;

export const isPlayable = (e: Pick<SearchEntry, "kind" | "source">): boolean => (e.kind === "film" || e.kind === "series") && (e.source === "library" || e.source === "iptv");
const title = (e: SearchEntry): TitleItem => ({ t: "title", key: e.key, e });

/** One entry of a section; null when it lacks what it needs to open. */
export function parseItem(raw: unknown): PageItem | null {
  const x = obj(raw);
  if (!x) return null;
  switch (x.kind) {
    case "programme": {
      const h = parseLiveHits([x])[0];
      return h ? { t: "programme", key: `g:${h.key}`, h } : null;
    }
    case "channel": {
      const c = parseChannelHits([x])[0];
      return c ? { t: "channel", key: `n:${c.id}`, c } : null;
    }
    case "list":
      return typeof x.slug === "string" && x.slug && typeof x.name === "string" && x.name
        ? { t: "list", key: `s:${x.slug}`, l: { slug: x.slug, name: x.name, count: typeof x.count === "number" ? x.count : undefined, source: typeof x.source === "string" ? x.source : undefined } }
        : null;
    case "episode": {
      const showId = x.iptvId; // the server finds episodes on IPTV only
      if (x.source !== "iptv" || typeof showId !== "string" || !IPTV_SHOW.test(showId)) return null;
      if (typeof x.title !== "string" || !x.title || typeof x.season !== "number") return null;
      const episode = typeof x.episode === "number" ? x.episode : null;
      return {
        t: "episode",
        key: `e:${showId}:${x.season}:${episode ?? x.title}`,
        ep: { source: "iptv", showId, title: x.title, show: typeof x.show === "string" && x.show ? x.show : null, season: x.season, episode, poster: typeof x.poster === "string" && x.poster ? x.poster : null, length: typeof x.runtime === "number" ? lengthText(x.runtime * 60) : null }, // minutes on the wire
      };
    }
    default: {
      const e = parseEntry(x);
      return e && entryItem(e);
    }
  }
}
const entryItem = (e: SearchEntry): PageItem => (e.kind === "person" ? { t: "person", key: e.key, e } : e.kind === "collection" ? { t: "collection", key: e.key, e } : title(e));

export interface Sections {
  best: SearchEntry | null;
  groups: Group[];
  canGet: boolean;
}
/** The server's own groups, in its order; null when it doesn't send them (then [toPage] builds them). */
export function parseSections(raw: unknown): Sections | null {
  const r = obj(raw);
  if (!r || !Array.isArray(r.sections)) return null;
  const groups: Group[] = [];
  for (const s of r.sections.map(obj)) {
    if (!s || !ORDER.includes(s.type as GroupType) || !Array.isArray(s.items)) continue;
    groups.push({ type: s.type as GroupType, items: s.items.map(parseItem).filter((x): x is PageItem => !!x) });
  }
  const b = parseEntry(r.best);
  // these groups say themselves what is offered beside a dub (`original`); anything else that plays here is not offered again
  for (const g of groups) for (const it of g.items) if (it.t === "title") delete it.e.dub;
  if (b) delete b.dub;
  return { best: b && isPlayable(b) ? b : null, groups, canGet: r.canGet === true };
}

/** The same film or show, whatever holds it: by TMDB id, or by name and year when one side has no id. */
export function sameTitle(a: SearchEntry, b: SearchEntry): boolean {
  if (a.key === b.key) return true;
  if (a.kind !== b.kind || (a.kind !== "film" && a.kind !== "series")) return false;
  if ((a.original && isPlayable(b)) || (b.original && isPlayable(a))) return false; // what plays is a foreign dub: the original stands beside it
  if ((a.dub && b.source === "discover") || (b.dub && a.source === "discover")) return false;
  if (a.tmdbId != null && b.tmdbId != null) return a.tmdbId === b.tmdbId;
  return a.year != null && a.year === b.year && norm(a.title) !== "" && norm(a.title) === norm(b.title);
}
const same = (a: PageItem, b: PageItem) => a.key === b.key || (a.t === "title" && b.t === "title" && sameTitle(a.e, b.e));

/** What stands where `old` stands once `now` is known. A title offered under Get it that turns out to be here becomes playable in place. */
function refreshed<T extends PageItem>(old: T, now: PageItem): T {
  if (old.t === "title" && now.t === "title") {
    if (old.e.source === "discover" && now.e.source === "discover") return { ...old, e: { ...now.e, key: old.e.key, original: old.e.original || now.e.original } };
    const better = old.e.key === now.e.key || (!isPlayable(old.e) && isPlayable(now.e));
    return better ? { ...old, e: now.e } : old;
  }
  return { ...now, key: old.key } as T;
}

/** Adds one item: over itself when it is on the page already, else at the end of its group (a new group goes last). */
function place(p: Page, item: PageItem, type: GroupType): void {
  if (p.best && same(p.best, item)) {
    p.best = refreshed(p.best, item);
    return;
  }
  for (const g of p.groups) {
    const i = g.items.findIndex((x) => same(x, item));
    if (i >= 0) {
      g.items[i] = refreshed(g.items[i], item);
      return;
    }
  }
  const g = p.groups.find((x) => x.type === type);
  if (g) g.items.push(item);
  else p.groups.push({ type, items: [item] });
}

export const isEmptyPage = (p: Page): boolean => !p.best && p.groups.every((g) => g.items.length === 0);
const finish = (p: Page): Page => ({ ...p, groups: p.groups.filter((g) => g.items.length > 0 && (g.type !== "get" || p.canGet)) });

/** The page without the titles this person's library turned out not to have: no tile, no heading over nothing, not counted. */
export function withoutGone(p: Page, gone: (id: string) => boolean): Page {
  const lost = (it: PageItem) => (it.t === "title" && it.e.source === "library" && gone(it.e.id!)) || (it.t === "episode" && it.ep.source === "library" && gone(it.ep.showId));
  if (!(p.best && lost(p.best)) && !p.groups.some((g) => g.items.some(lost))) return p;
  return finish({ ...p, best: p.best && lost(p.best) ? null : p.best, groups: p.groups.map((g) => ({ ...g, items: g.items.filter((it) => !lost(it)) })) });
}

/** A later answer for the SAME words. What is on screen keeps its place; new items join the end of their own group; a group that
 *  appears late goes below the others; a best match that turns up late is only one more thing to watch. */
export function mergePage(cur: Page, next: Page): Page {
  if (isEmptyPage(cur)) return next;
  const p: Page = { ...cur, canGet: cur.canGet || next.canGet, best: cur.best, groups: cur.groups.map((g) => ({ type: g.type, items: [...g.items] })), untitled: [...new Set([...cur.untitled, ...next.untitled])] };
  if (next.best) place(p, next.best, "ready");
  for (const g of next.groups) for (const it of g.items) place(p, it, g.type);
  return finish(p);
}

// ---------- the same groups from an answer without `sections` ----------

const bare = { score: 0, quality: [], tech: [] };
const libEntry = (h: LibHit, kind: "film" | "series"): SearchEntry => ({ ...bare, key: `l:${h.id}`, kind, source: "library", title: h.name, id: h.id, year: h.year });
const discoverEntry = (d: DiscoverHit): SearchEntry => {
  const kind = d.mediaType === "tv" ? "series" : "film";
  return { ...bare, key: `d:${kind}:${d.tmdbId}`, kind, source: "discover", title: d.title, tmdbId: d.tmdbId, year: d.year, posterUrl: d.posterUrl, requested: d.requested, progress: d.progress };
};

/** What the server marks `original` in its groups, worked out: everything that plays of this title is a foreign dub. */
function markOriginals(list: SearchEntry[]): SearchEntry[] {
  const copies = (e: SearchEntry) => list.filter((x) => isPlayable(x) && x.kind === e.kind && x.tmdbId != null && x.tmdbId === e.tmdbId);
  return list.map((e) => {
    if (e.source !== "discover" || e.original) return e;
    const here = copies(e);
    return here.length && here.every((x) => x.dub) ? { ...e, original: true, key: `${e.key}:original` } : e;
  });
}

/** Everything an older server found, as one list. Before `results` there were only separate groups. */
const entriesOf = (r: SearchResult): SearchEntry[] => markOriginals(foundIn(r));
function foundIn(r: SearchResult): SearchEntry[] {
  const more = r.discover.map(discoverEntry);
  if (r.results) return [...r.results, ...more];
  return [
    ...r.films.map((h) => libEntry(h, "film")),
    ...r.shows.map((h) => libEntry(h, "series")),
    ...r.iptv.map((h): SearchEntry => ({ ...bare, key: `i:${h.iptvId}`, kind: h.kind === "series" ? "series" : "film", source: "iptv", title: h.name, iptvId: h.iptvId, year: h.year, rating: h.rating, poster: h.poster, backdrop: h.backdrop, quality: h.quality, tech: h.tech })),
    ...r.people.map((h): SearchEntry => ({ ...bare, key: `p:${h.personId}`, kind: "person", source: "library", title: h.name, personId: h.personId, role: h.role, imageTag: h.imageTag, filmCount: h.filmCount })),
    ...r.collections.map((c): SearchEntry => ({ ...bare, key: c.hubId ? `h:${c.hubId}` : `c:${c.tmdbCollectionId}`, kind: "collection", source: "library", title: c.name, hubId: c.hubId, tmdbCollectionId: c.tmdbCollectionId ?? undefined, collMediaType: c.mediaType, inLibrary: c.inLibrary, total: c.total })),
    ...more,
  ];
}

/** Good enough to lead the page: the words are the title, or (from 4 letters on) its beginning. */
const strong = (name: string, texts: string[]) => texts.some((t) => matchTier(name, t) === 0 || (norm(t).length >= 4 && matchTier(name, t) === 1));

function build(list: SearchEntry[], intent: SearchIntent, extra: { episodes?: PageItem[]; live?: PageItem[]; lists?: PageItem[] }, liveFirst: boolean, canGet: boolean): { best: SearchEntry | null; groups: Group[] } {
  const texts = [intent.raw, intent.text].filter(Boolean);
  const ranked = rankEntries(list, texts, intent.years);
  const titles = ranked.filter((e) => e.kind === "film" || e.kind === "series");
  const first = titles[0];
  const best = !liveFirst && first && isPlayable(first) && strong(first.title, texts) ? first : null;
  const by: Record<GroupType, PageItem[]> = {
    ready: [...titles.filter((e) => e !== best && isPlayable(e)).map(title), ...(extra.episodes ?? [])],
    live: extra.live ?? [],
    get: canGet ? titles.filter((e) => e.source === "discover").map(title) : [],
    people: ranked.filter((e) => e.kind === "person").map(entryItem),
    more: [...ranked.filter((e) => e.kind === "collection").map(entryItem), ...(extra.lists ?? [])],
  };
  const order = liveFirst ? ["live" as const, ...ORDER.filter((t) => t !== "live")] : ORDER;
  return { best, groups: order.map((type) => ({ type, items: by[type] })) };
}

/** An answer as the page. `isAdmin`: today's rule for Get it, used only when the server doesn't say (`canGet`). */
export function toPage(r: SearchResult, words: string, intent: SearchIntent, isAdmin: boolean): Page {
  let from: { best: SearchEntry | null; groups: Group[]; canGet: boolean };
  const sent = parseSections(r.grouped);
  if (sent) from = sent;
  else {
    const live: PageItem[] = [...(r.live ?? []).map((h): PageItem => ({ t: "programme", key: `g:${h.key}`, h })), ...(r.channels ?? []).map((c): PageItem => ({ t: "channel", key: `n:${c.id}`, c }))];
    const lists = r.lists.map((l): PageItem => ({ t: "list", key: `s:${l.slug}`, l }));
    from = { ...build(entriesOf(r), intent, { live, lists }, live.length > 0 && (r.liveFirst ?? (r.sportQuery || intent.live)), isAdmin), canGet: isAdmin };
  }
  return assemble(from, { fixed: fixedLine(words, r.qFixed), chips: filterChips(r.filters), text: r.text, filters: r.filters, untitled: r.untitled });
}

function assemble(from: { best: SearchEntry | null; groups: Group[]; canGet: boolean }, rest: Pick<Page, "fixed" | "chips" | "text" | "filters" | "untitled">): Page {
  const p: Page = { ...rest, best: from.best && title(from.best), groups: [], canGet: from.canGet };
  for (const g of from.groups) {
    if (!p.groups.some((x) => x.type === g.type)) p.groups.push({ type: g.type, items: [] }); // the order given
    for (const it of g.items) place(p, it, g.type);
  }
  return finish(p);
}

/** Jellyfin's own search as the page (a server without /v1/search). */
export function pageFromItems(items: Item[], intent: SearchIntent): Page {
  const id = (s: string) => s.toLowerCase().replace(/-/g, "");
  const list = items
    .filter((i) => i.Type === "Movie" || i.Type === "Series")
    .map((i): SearchEntry => ({ ...bare, key: `l:${id(i.Id)}`, kind: i.Type === "Series" ? "series" : "film", source: "library", title: i.Name, id: id(i.Id), year: i.ProductionYear }));
  const episodes = items.flatMap((i): PageItem[] =>
    i.Type === "Episode" && i.SeriesId && i.ParentIndexNumber != null
      ? [{ t: "episode", key: `e:${id(i.SeriesId)}:${i.ParentIndexNumber}:${i.IndexNumber ?? i.Name}`, ep: { source: "library", showId: id(i.SeriesId), title: i.Name, show: i.SeriesName ?? null, season: i.ParentIndexNumber, episode: i.IndexNumber ?? null, poster: null, length: episodeLength(i) } }]
      : [],
  );
  return assemble({ ...build(list, intent, { episodes }, false, false), canGet: false }, { fixed: null, chips: [], text: "", filters: {}, untitled: [] });
}

// ---------- words ----------

const n = (x: number, one: string, many = `${one}s`) => `${x} ${x === 1 ? one : many}`;
export const plural = n;

/** Under a title: "2009 · Film", "2019 · 3 seasons", "2019 · S2 E3" when the words named one. */
export function titleLine(e: SearchEntry): string {
  const what = e.kind === "film" ? "Film" : e.season != null ? seasonHint(e) : e.seasons ? n(e.seasons, "season") : "Series";
  return [e.year, what].filter(Boolean).join(" · ");
}
/** "S1 E1 · 42 min · Tidewrack": the show last, because a phone tile has room for about 16 letters and cuts the end. */
export const episodeLine = (ep: EpisodeHit): string => [`S${ep.season}${ep.episode != null ? ` E${ep.episode}` : ""}`, ep.length, ep.show].filter(Boolean).join(" · ");

/** The button under a title that isn't here. `added`: asked for on this page a moment ago. A film on its way is done; a show can
 *  still get more seasons, so its button keeps opening the sheet. */
export function getButton(e: SearchEntry, added: boolean): { state: string | null; progress: number | null; done: boolean; word: string; label: string } {
  const state = e.requested ?? (added ? "requested" : null);
  const said = stateText(state, e.progress);
  const word = said ?? (e.original ? "Get the original" : "Get it");
  const done = !!said && e.kind !== "series";
  const what = `${e.title}, ${titleLine(e)}`;
  return { state, progress: e.progress ?? null, done, word, label: said ? `${what}, ${said}${done ? "" : ". Get more seasons"}` : `${word}: ${what}` };
}

/** The button's word for something that can be played. */
export const playWord = (source: "library" | "iptv" | "discover"): "Play" | "Watch" => (source === "library" ? "Play" : "Watch");

const COUNTED: Record<GroupType, (x: number) => string> = {
  ready: (x) => `${x} ready to watch`,
  live: (x) => `${x} live or upcoming`,
  get: (x) => `${x} to get`,
  people: (x) => n(x, "person", "people"),
  more: (x) => n(x, "collection or list", "collections and lists"),
};
/** What a screen reader is told, once per search. */
export function announcement(p: Page, words: string): string {
  if (isEmptyPage(p)) return `Nothing found for ${words}`;
  const parts = p.groups.map((g) => COUNTED[g.type](g.items.length));
  return [p.best ? `Best match: ${p.best.e.title}` : null, ...parts].filter(Boolean).join(", ");
}

/** Where an item stands on the page, 1 = the first (for the click log). */
export function positionOf(p: Page, key: string): number {
  const all = [...(p.best ? [p.best as PageItem] : []), ...p.groups.flatMap((g) => g.items)];
  return all.findIndex((x) => x.key === key) + 1;
}

const dayOf = (d: Date) => `${d.getFullYear()}-${d.getMonth()}-${d.getDate()}`;
/** The column in front of a programme: LIVE, REPLAY, the time today, else the day (then `time` goes with the channel). `now` in seconds. */
export function liveWhen(h: Pick<LiveHit, "start" | "stop" | "startsAt" | "phase" | "replay" | "fixture">, now: number): { label: string; time: string | null; on: boolean } {
  const on = h.start <= now && now < h.stop;
  if (h.replay || h.fixture?.replay) return { label: "REPLAY", time: on ? null : dayAndTime(h.start, now), on };
  const pre = isPre(h.startsAt, now, h.phase);
  if (on && pre) return { label: clockS(h.startsAt!), time: "Coverage is on", on };
  if (on) return { label: "LIVE", time: null, on };
  const at = pre ? h.startsAt! : h.start; // the game itself, not the coverage before it
  const s = new Date(at * 1000);
  if (dayOf(s) === dayOf(new Date(now * 1000))) return { label: clockS(at), time: null, on };
  return { label: dayName(s, now), time: clockS(at), on };
}
function dayName(s: Date, now: number): string {
  const t = new Date(now * 1000);
  t.setDate(t.getDate() + 1);
  return dayOf(s) === dayOf(t) ? "Tomorrow" : s.toLocaleDateString("en-GB", { weekday: "short" });
}
/** "Today 7:40 pm", "Tomorrow 9:30 am", "Sat 9:30 am". */
export const dayTime = (at: number, now: number): string => {
  const s = new Date(at * 1000);
  return `${dayOf(s) === dayOf(new Date(now * 1000)) ? "Today" : dayName(s, now)} ${clockS(at)}`;
};
const dayAndTime = (at: number, now: number) => (dayOf(new Date(at * 1000)) === dayOf(new Date(now * 1000)) ? clockS(at) : `${dayName(new Date(at * 1000), now)} ${clockS(at)}`);
