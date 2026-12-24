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

/** Credits count as the episode being watched only when they start this far in (a wrong chapter marker mid-episode must not mark it played). */
export const CREDITS_PLAYED_FRAC = 0.85;

/** The start of the credits part [pos] is in (title timeline), or null. */
export function creditsStartAt(skip: readonly SkipSeg[] | null | undefined, pos: number): number | null {
  return skip?.find((x) => x.kind === "credits" && pos >= x.s && pos < x.e)?.s ?? null;
}

export interface FinalProgress {
  pos: number;
  dur: number;
  played: boolean;
}

/**
 * The one last progress report for this mount, worked out from the position read BEFORE teardown (which resets the clock).
 * [creditsStart] is set for a credits press: from [CREDITS_PLAYED_FRAC] of the length that is "watched" at full length; earlier it
 * is the real position, not played. Null = nothing to save (no key / length, a channel, a growing recording, under 5 s in).
 */
export function finalProgress(o: { key: string | null; pos: number; dur: number; creditsStart: number | null; skip: boolean }): FinalProgress | null {
  if (!o.key || o.skip) return null;
  if (!(o.dur > 0)) return o.pos >= 5 ? { pos: Math.floor(o.pos), dur: 0, played: false } : null; // length unknown: the place still counts
  const dur = Math.floor(o.dur);
  if (o.creditsStart != null && o.creditsStart >= o.dur * CREDITS_PLAYED_FRAC) return { pos: dur, dur, played: true };
  if (!(o.pos >= 5)) return null;
  return { pos: Math.min(Math.floor(o.pos), dur), dur, played: false };
}

/** The play-watch "finished" signal for a credits press: only when the final report marked the episode watched (nothing saved = not finished). */
export const endedWatched = (f: FinalProgress | null): boolean => !!f?.played;

/** After the final report no other report for that key may follow (teardown has reset the clock: it would read 0 or the remux offset). */
export const reportBlocked = (key: string | null, sentKey: string | null): boolean => !!key && key === sentKey;

/**
 * The page is going away (tab hidden, then closed): one last report, once per place. Returns the stamp to remember, or null when
 * the same key at the same second was already sent on leaving (visibilitychange and pagehide both fire on a close).
 */
export function leavingDue(last: string | null, key: string, pos: number): string | null {
  const stamp = `${key}@${Math.floor(pos)}`;
  return stamp === last ? null : stamp;
}
