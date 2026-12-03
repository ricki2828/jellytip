// "Skip credits" on the IPTV episode player: with a next episode the press plays it (same button as the library player,
// lib/skipParts skipAction). The next episode is the series' own season list through lib/splitNext (IPTV only: no library copy, so
// every IPTV episode has a slot), the one rule the series page and both players share. Pure; tested in test/iptvNext.test.ts.
// One-connection rule: nothing here opens a stream. The path is only ever used from a press.
import { targetPath, type PlayTarget } from "./iptvPlay.ts";
import { iptvResumeAt, nextAfter, splitEpisodes } from "./splitNext.ts";
import type { VodEpisode } from "./iptvVod.ts";
import type { SkipSeg } from "./skipParts.ts";

export interface IptvNext {
  /** The episode's id (the `episode=` of the play route). */
  id: string;
  season: number;
  episode: number;
  /** Seconds to resume from (0 = the start), as the series page. */
  resumeAt: number;
}

type Seasons = readonly { season: number; episodes: readonly VodEpisode[] }[] | null | undefined;

/** The episode after [episodeId] (last of a season = first of the next); null = none, an unknown list or episode, or a special. */
export function iptvNextAfter(seasons: Seasons, episodeId: string | null | undefined): IptvNext | null {
  if (!seasons?.length || !episodeId) return null;
  const eps = splitEpisodes([], seasons, []);
  const cur = eps.find((e) => e.iptv?.id === episodeId);
  if (!cur) return null;
  const n = nextAfter(eps, cur.season, cur.episode);
  if (!n?.iptv) return null;
  return { id: n.iptv.id, season: n.season, episode: n.episode, resumeAt: iptvResumeAt(n.iptv) };
}

/** The series page's route for that episode (series copy kept), titled as the page titles it. */
export function iptvNextPath(seriesId: string, showTitle: string, n: IptvNext): string {
  const t: PlayTarget = { series: seriesId, episode: n.id };
  return `${targetPath(t)}&t=${encodeURIComponent(`${showTitle} · S${n.season} E${n.episode}`)}${n.resumeAt ? `&resume=${n.resumeAt}` : ""}`;
}

/** The season list is asked for only by an IPTV episode that has a credits part to skip (no request for films, live, or no credits). */
export function wantsNextLookup(t: PlayTarget, skip: readonly SkipSeg[] | null | undefined): boolean {
  return !!(t.series && t.episode && skip?.some((s) => s.kind === "credits"));
}
