// "Skip credits" on the IPTV episode player: with a next episode the press plays it (same button as the library player,
// lib/skipParts skipAction). The next episode is the series' own season list through lib/splitNext (IPTV only: no library copy, so
// every IPTV episode has a slot), the one rule the series page and both players share. Pure; tested in test/iptvNext.test.ts.
// One-connection rule: nothing here opens a stream. The path is only ever used from a press.
import { targetPath, type PlayTarget } from "./iptvPlay.ts";
import { iptvResumeAt, nextAfter, splitEpisodes, type SplitLibEp } from "./splitNext.ts";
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

/** The library's copy of the show, as lib/playerNext's merge takes it (null = no library copy, or the lookup failed). */
export interface LibCopy {
  episodes: readonly SplitLibEp[];
  seasons: readonly number[];
}

/**
 * Where a credits press goes: the merged library + IPTV order (lib/playerNext's rule), so a library copy wins the slot and plays in
 * the library player (/play/<id>); an IPTV-only slot goes to the IPTV route. No library copy or a failed lookup = IPTV only. Null = none.
 */
export function iptvNextRoute(seriesId: string, showTitle: string, episodeId: string | null | undefined, seasons: Seasons, lib: LibCopy | null): string | null {
  if (lib && seasons?.length && episodeId) {
    const eps = splitEpisodes(lib.episodes, seasons, lib.seasons);
    const cur = eps.find((e) => e.iptv?.id === episodeId);
    if (cur) {
      const n = nextAfter(eps, cur.season, cur.episode);
      if (!n) return null;
      if (n.lib) return `/play/${n.lib.id}`;
      if (n.iptv) return iptvNextPath(seriesId, showTitle, { id: n.iptv.id, season: n.season, episode: n.episode, resumeAt: iptvResumeAt(n.iptv) });
      return null;
    }
  }
  const n = iptvNextAfter(seasons, episodeId);
  return n ? iptvNextPath(seriesId, showTitle, n) : null;
}

/** Progress to save when the credits press ends the episode: the whole length, watched. Null = nothing to save (no key / length, a channel). */
export function finishPayload(key: string | null, dur: number, channel: boolean): { pos: number; dur: number } | null {
  if (!key || channel || !(dur > 0)) return null;
  return { pos: Math.floor(dur), dur: Math.floor(dur) };
}

/** The player's own progress report is skipped for an episode the press already finished (teardown has reset the clock: it would read 0 or the remux offset). */
export const reportBlocked = (key: string | null, finishedKey: string | null): boolean => !!key && key === finishedKey;
