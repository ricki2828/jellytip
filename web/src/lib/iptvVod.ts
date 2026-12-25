// IPTV films / series in the normal pages (pure; tested in web/test/iptvVod.test.ts). Contract: ~/ai/plans/jellytip-iptv.md
// "IPTV movies / series" and "Rows + franchises". Anything with source "iptv" gets the corner dot + "via IPTV".
import { parseFailFor, type LastFail } from "./streamFail.ts";
import { parseTech } from "./techBadges.ts";
import { trailerEndMs, trailerStartMs } from "./trailerStart.ts";

export interface VodProgress {
  position: number;
  duration: number;
  played?: boolean;
}

export interface VodItem {
  /** Newest failed play of this copy (additive; absent = no known problem). */
  lastFail?: LastFail | null;
  id: string;
  source: "iptv";
  kind: "movie" | "series";
  tmdbId?: number | null;
  title: string;
  year?: number | null;
  releaseDate?: string | null;
  quality: string[];
  /** Premium formats from the provider's title tokens (contract "Tech badges"); [] when not said. */
  tech: string[];
  /** The server could not confirm this copy's audio is English (best copy available, language unknown); absent otherwise. */
  langUnknown?: boolean;
  poster?: string | null;
  backdrop?: string | null;
  overview?: string | null;
  rating?: number | null;
  providerName?: string;
  category?: string | null;
  progress?: VodProgress | null;
  /** Watched (the server's `played`, or 92%+ of the way through). */
  played?: boolean;
  /** On the person's My list; null/absent when the server doesn't say (no toggle then). */
  favourite?: boolean | null;
  /** This person's thumb on the title (1 up, -1 down); absent when none or the server doesn't say. */
  thumb?: 1 | -1 | 0 | null;
  /** Hidden from rows and picks ("Not interested"). */
  notInterested?: boolean;
  /** TMDB genre ids of this kind (list route; absent = not said). */
  genreIds?: number[];
}

export interface VodEpisode {
  /** Watched (the server's `played`, or progress.played). */
  played?: boolean;
  id: string;
  episodeId: string;
  episode: number;
  title?: string | null;
  /** Seconds (parsed from the server's minutes); null = not known. */
  runtime?: number | null;
  overview?: string | null;
  still?: string | null;
  progress?: VodProgress | null;
  lastFail?: LastFail | null;
}

/** One way to watch the title (companion `copies`, best first). The server fields after lastFail are additive: older servers omit them. */
export interface VodCopy {
  id: string;
  providerTitle?: string;
  providerName?: string;
  quality?: string[];
  /** 4k | fhd | hd | sd; absent when the name and panel say nothing. */
  res?: string | null;
  /** en | multi | unknown | sub | foreign, with a display label ("English", "Subtitled", "German"). */
  lang?: string | null;
  langLabel?: string | null;
  /** The copy's group is switched on in the person's IPTV settings (false = found in the whole provider catalogue). */
  opted?: boolean;
  current?: boolean;
  lastFail?: LastFail | null;
}

export interface VodDetail extends VodItem {
  runtime?: number | null;
  genre?: string | null;
  cast?: string | null;
  /** TMDB cast with portraits (`profile`: companion-relative proxy path or a TMDB URL). */
  castList?: { name: string; character?: string | null; profile?: string | null }[];
  /** Title logo art (proxy path or TMDB URL). */
  logo?: string | null;
  /** Trailer address: a web link, or a companion-relative video path. */
  trailer?: string | null;
  /** Where the trailer starts when it plays by itself (ms); null = not known. The Trailer button ignores it. */
  trailerStartMs?: number | null;
  /** Where its end cards begin (ms); null = plays to the end. */
  trailerEndMs?: number | null;
  director?: string | null;
  copies?: VodCopy[];
  seasons?: { season: number; episodes: VodEpisode[] }[];
}

/** Franchise gap-fill: a part the library lacks but the person's IPTV has. */
export interface IptvPart {
  id: string;
  title: string;
  year?: number | null;
  quality?: string[];
  tech?: string[];
  poster?: string | null;
  backdrop?: string | null;
  providerName?: string;
  rating?: number | null;
}

export const VOD_ID_RE = /^[A-Za-z0-9_-]{1,40}:[ms]:[A-Za-z0-9_.-]{1,64}$/;
const EP_ID_RE = /^[A-Za-z0-9_-]{1,40}:e:[A-Za-z0-9_.-]{1,64}$/;

const str = (v: unknown): string | null => (typeof v === "string" && v ? v : null);
const num = (v: unknown): number | null => (typeof v === "number" && isFinite(v) ? v : null);
const strs = (v: unknown): string[] => (Array.isArray(v) ? v.filter((x): x is string => typeof x === "string" && !!x) : []);

function progress(v: unknown): VodProgress | null {
  const p = v as Partial<VodProgress> | null;
  if (!p || typeof p !== "object" || (!num(p.duration) && !num(p.position))) return null;
  return { position: num(p.position) ?? 0, duration: num(p.duration) ?? 0, played: p.played === true };
}

/** One VodItem; null when it has no usable id or title. */
export function parseVodItem(raw: unknown): VodItem | null {
  const r = raw as Record<string, unknown> | null;
  if (!r || typeof r !== "object") return null;
  const id = str(r.id);
  const title = str(r.title);
  if (!id || !VOD_ID_RE.test(id) || !title) return null;
  return {
    id,
    source: "iptv",
    kind: r.kind === "series" || id.includes(":s:") ? "series" : "movie",
    tmdbId: num(r.tmdbId),
    title,
    year: num(r.year),
    releaseDate: str(r.releaseDate),
    quality: strs(r.quality),
    tech: parseTech(r.tech),
    ...(r.langUnknown === true ? { langUnknown: true } : {}),
    poster: str(r.poster),
    backdrop: str(r.backdrop),
    overview: str(r.overview),
    rating: num(r.rating),
    providerName: str(r.providerName) ?? undefined,
    category: str(r.category),
    progress: progress(r.progress),
    played: r.played === true || (progress(r.progress)?.played ?? false),
    favourite: typeof r.favourite === "boolean" ? r.favourite : null,
    // absent = the server doesn't say (keep whatever reactions loaded); 0 = says none
    ...(r.thumb === 1 || r.thumb === -1 || r.thumb === 0 ? { thumb: r.thumb } : {}),
    ...(typeof r.notInterested === "boolean" ? { notInterested: r.notInterested } : {}),
    ...(Array.isArray(r.genreIds) ? { genreIds: (r.genreIds as unknown[]).filter((g): g is number => typeof g === "number" && Number.isFinite(g)) } : {}),
  };
}

export function parseVodItems(raw: unknown): VodItem[] {
  if (!Array.isArray(raw)) return [];
  const seen = new Set<string>();
  const out: VodItem[] = [];
  for (const x of raw) {
    const v = parseVodItem(x);
    if (v && !seen.has(v.id)) {
      seen.add(v.id);
      out.push(v);
    }
  }
  return out;
}

/** /vod/{id}: the item plus details and (series) seasons with valid episode ids only. */
/** An episode's `runtime` is in MINUTES on the wire (a film's, on the item itself, is in seconds); 0 or absent = not known. */
const epSeconds = (e: Record<string, unknown>): number | null => {
  const min = num(e.runtime);
  return min != null && min > 0 ? min * 60 : null;
};

export function parseVodDetail(raw: unknown): VodDetail | null {
  const base = parseVodItem(raw);
  if (!base) return null;
  const r = raw as Record<string, unknown>;
  const seasons = Array.isArray(r.seasons)
    ? (r.seasons as Record<string, unknown>[])
        .filter((s) => s && num(s.season) != null)
        .map((s) => ({
          season: num(s.season)!,
          episodes: (Array.isArray(s.episodes) ? (s.episodes as Record<string, unknown>[]) : [])
            .filter((e) => e && typeof e.id === "string" && EP_ID_RE.test(e.id))
            .map((e) => ({
              id: e.id as string,
              episodeId: str(e.episodeId) ?? (e.id as string).split(":e:")[1],
              episode: num(e.episode) ?? 0,
              title: str(e.title),
              runtime: epSeconds(e),
              overview: str(e.overview),
              still: str(e.still),
              progress: progress(e.progress),
              played: e.played === true || (progress(e.progress)?.played ?? false),
              lastFail: parseFailFor(e.id as string, e.lastFail),
            })),
        }))
        .filter((s) => s.episodes.length > 0)
        .sort((a, b) => a.season - b.season)
    : undefined;
  const castList = Array.isArray(r.cast)
    ? (r.cast as Record<string, unknown>[])
        .map((c) => ({ name: str(c?.name), character: str(c?.character), profile: str(c?.profile) }))
        .filter((c): c is { name: string; character: string | null; profile: string | null } => !!c.name)
        .slice(0, 20)
    : undefined;
  const genres = strs(r.genres);
  return {
    ...base,
    runtime: num(r.runtime),
    genre: str(r.genre) ?? (genres.length ? genres.slice(0, 3).join(", ") : null),
    cast: typeof r.cast === "string" ? str(r.cast) : castList?.length ? castList.slice(0, 4).map((c) => c.name).join(", ") : null,
    castList,
    logo: str(r.logo),
    trailer: str(r.trailer),
    trailerStartMs: trailerStartMs(r.trailerStartMs),
    trailerEndMs: trailerEndMs(r.trailerEndMs),
    director: str(r.director),
    seasons,
    lastFail: parseFailFor(base.id, r.lastFail),
    copies: Array.isArray(r.copies)
      ? (r.copies as Record<string, unknown>[])
          .filter((c) => c && typeof c.id === "string" && VOD_ID_RE.test(c.id))
          .map((c) => ({
            id: c.id as string,
            providerTitle: str(c.providerTitle) ?? undefined,
            providerName: str(c.providerName) ?? undefined,
            quality: strs(c.quality),
            res: str(c.res),
            lang: str(c.lang),
            langLabel: str(c.langLabel),
            ...(typeof c.opted === "boolean" ? { opted: c.opted } : {}),
            ...(c.current === true ? { current: true } : {}),
            lastFail: parseFailFor(c.id as string, c.lastFail),
          }))
      : undefined,
  };
}

/** The franchise part's IPTV copy, when the server attached one. */
export function iptvPart(p: { source?: unknown; iptv?: unknown } | null | undefined): IptvPart | null {
  if (!p || p.source !== "iptv") return null;
  const i = p.iptv as Record<string, unknown> | null;
  const id = str(i?.id);
  if (!i || !id || !VOD_ID_RE.test(id)) return null;
  return { id, title: str(i.title) ?? "", year: num(i.year), quality: strs(i.quality), tech: parseTech(i.tech), poster: str(i.poster), backdrop: str(i.backdrop), providerName: str(i.providerName) ?? undefined, rating: num(i.rating) };
}

/** Formats for badges: the server's `tech`, else what the quality tokens say (older servers); a "3d" token always counts. */
export function vodTech(v: { tech?: string[]; quality?: string[] }): string[] {
  const q = v.quality ?? [];
  const tech = v.tech?.length ? v.tech : [...(q.includes("4k") ? ["4K"] : []), ...(q.includes("hdr") ? ["HDR"] : [])];
  return !tech.includes("3D") && q.some((x) => x.toLowerCase() === "3d") ? [...tech, "3D"] : tech;
}

/** Route to an IPTV title's details. */
export const vodPath = (id: string) => `/iptv/item?id=${encodeURIComponent(id)}`;

/** GET /v1/people/{id}/credits → the person's films and shows the library lacks but the caller's IPTV has, and whether more is still being checked. */
export function parseCredits(raw: unknown): { iptvItems: VodItem[]; pending: boolean } {
  const r = raw && typeof raw === "object" ? (raw as Record<string, unknown>) : {};
  const iptv = r.iptv && typeof r.iptv === "object" ? (r.iptv as Record<string, unknown>) : {};
  return { iptvItems: [...parseVodItems(iptv.iptvItems), ...parseVodItems(iptv.moreItems)], pending: r.pending === true };
}

/** Key the server stores (and /v1/me/reactions returns) for an IPTV title, so reactions load straight into the buttons: the TMDB id when known (one rating across copies and the library), else the IPTV id. */
export const tasteKey = (t: { id: string; kind: "movie" | "series"; tmdbId?: number | null }) => (t.tmdbId ? (t.kind === "series" ? `tmdb:tv:${t.tmdbId}` : `tmdb:${t.tmdbId}`) : `iptv:${t.id}`);
