// The page of a title that isn't here (Ricki 25-Dec: a search result we don't have opens its details, and Get it lives there).
// Pure; tested in web/test/missingTitle.test.ts. The server decides who may see it: GET /v1/titles/{movie|tv}/{id} refuses a kids profile.
import { requestState, type SearchEntry } from "./search.ts";

export type Media = "movie" | "tv";
const mediaOf = (e: Pick<SearchEntry, "kind">): Media => (e.kind === "series" ? "tv" : "movie");
const keyOf = (media: Media, tmdbId: number) => `${media}:${tmdbId}`;

/** Its page; null when there is no number to ask for. The words travel along for a reload while the server can't answer. */
export function missingPath(e: SearchEntry): string | null {
  if (e.source !== "discover" || e.tmdbId == null || (e.kind !== "film" && e.kind !== "series")) return null;
  const q = new URLSearchParams({ t: e.title, ...(e.year ? { y: String(e.year) } : {}), ...(e.original ? { original: "1" } : {}) });
  return `/title/${mediaOf(e)}/${e.tmdbId}?${q}`;
}

/** A title a list, a collection or Discover shows that isn't here, as the page wants it; null without a number to ask for. */
export interface MissingPick {
  title: string;
  year?: number | null;
  tmdbId?: number | null;
  /** Default movie. */
  mediaType?: Media;
  posterUrl?: string | null;
  /** none | requested | downloading | in_library */
  state?: string | null;
  progress?: number | null;
}
export function pickEntry(p: MissingPick): SearchEntry | null {
  if (p.tmdbId == null) return null;
  const kind = p.mediaType === "tv" ? "series" : "film";
  const requested = p.state && p.state !== "none" ? p.state : null;
  return { key: `d:${kind}:${p.tmdbId}`, kind, source: "discover", title: p.title, year: p.year ?? null, tmdbId: p.tmdbId, score: 0, quality: [], tech: [], posterUrl: p.posterUrl ?? null, requested, progress: requested ? p.progress ?? null : null };
}

export interface MissingDetails {
  title: string;
  year: number | null;
  overview: string | null;
  backdrop: string | null;
  poster: string | null;
  logo: string | null;
  genres: string[];
  /** Seconds. */
  runtime: number | null;
  seasons: number | null;
  rating: number | null;
  cast: { name: string; character: string | null; profile: string | null }[];
  /** Get it's state: "requested", "downloading" (with `progress`), "in_library"; null = nobody asked. */
  requested: string | null;
  progress: number | null;
  /** The server could read that state; false = null above means "not known". */
  stateKnown: boolean;
  /** It has landed in the library: open it instead. */
  itemId: string | null;
}

const str = (v: unknown) => (typeof v === "string" && v ? v : null);
const num = (v: unknown) => (typeof v === "number" && Number.isFinite(v) && v > 0 ? v : null);
const list = (v: unknown): unknown[] => (Array.isArray(v) ? v : []);

/** The server's answer; null when it isn't one for this title. */
export function parseDetails(raw: unknown, tmdbId: number): MissingDetails | null {
  const r = raw && typeof raw === "object" ? (raw as Record<string, unknown>) : {};
  const title = str(r.title);
  if (!title || r.tmdbId !== tmdbId || r.canGet !== true) return null;
  const { requested, progress } = requestState(r.requested);
  return {
    title,
    year: num(r.year),
    overview: str(r.overview),
    backdrop: str(r.backdrop),
    poster: str(r.poster),
    logo: str(r.logo),
    genres: list(r.genres).flatMap((g) => str(g) ?? []),
    runtime: num(r.runtime),
    seasons: num(r.seasons),
    rating: num(r.rating),
    cast: list(r.cast).flatMap((c) => {
      const p = c && typeof c === "object" ? (c as Record<string, unknown>) : {};
      const name = str(p.name);
      return name ? [{ name, character: str(p.character), profile: str(p.profile) }] : [];
    }),
    requested,
    progress,
    stateKnown: "requested" in r,
    itemId: typeof r.itemId === "string" && /^[0-9a-f]{32}$/i.test(r.itemId) ? r.itemId : null,
  };
}

/** What this session knows about titles that aren't here, per person: what the search said (shown while the page loads, or when the
 *  server has no details), and what was asked for (Back to the search shows it at once). */
export class MissingMemory {
  private user = "";
  private entries = new Map<string, SearchEntry>();
  private added = new Map<string, number>();

  private at(user: string) {
    if (user === this.user) return;
    this.user = user;
    this.entries.clear();
    this.added.clear();
  }
  /** Opened from a list the server made for this person: that list only has titles they may get. */
  open(user: string, e: SearchEntry) {
    this.at(user);
    if (e.tmdbId != null) this.entries.set(keyOf(mediaOf(e), e.tmdbId), e);
  }
  entry(user: string, media: Media, tmdbId: number): SearchEntry | null {
    this.at(user);
    return this.entries.get(keyOf(media, tmdbId)) ?? null;
  }
  ask(user: string, media: Media, tmdbId: number, now = Date.now()) {
    this.at(user);
    this.added.set(keyOf(media, tmdbId), now);
  }
  /** The server, asked after the request, says nobody asked: it was removed again. Its list may be 20 s old, so a request
   *  of the last half minute stays. True = forgotten. */
  forget(user: string, media: Media, tmdbId: number, now = Date.now()): boolean {
    this.at(user);
    const key = keyOf(media, tmdbId);
    const at = this.added.get(key);
    return at != null && now - at > 30_000 && this.added.delete(key);
  }
  /** A new search asks the server anew; only Back to the old answer needs the marks. */
  newSearch() {
    this.added.clear();
  }
  asked(user: string, e: Pick<SearchEntry, "kind" | "tmdbId">): boolean {
    this.at(user);
    return e.tmdbId != null && this.added.has(keyOf(mediaOf(e), e.tmdbId));
  }
}

export const missingMemory = new MissingMemory();

export type Answer = "loading" | "ok" | "denied" | "failed";
/** Is Get it on the page? The server said this person may; while it can't say, only for a title their own search offered. */
export const mayGet = (answer: Answer, offered: boolean): boolean => answer === "ok" || (answer !== "denied" && offered);

/** "2 h 5 min". */
export const minutes = (seconds: number | null): string | null => {
  const m = seconds ? Math.round(seconds / 60) : 0;
  return m < 1 ? null : m < 60 ? `${m} min` : [`${Math.floor(m / 60)} h`, m % 60 ? `${m % 60} min` : ""].filter(Boolean).join(" ");
};
