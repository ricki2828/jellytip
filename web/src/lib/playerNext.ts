// In-player "Up next" over a SPLIT show (part library, part IPTV). One rule with the series page and the Next Up row: the merged
// episode list of lib/splitNext (splitEpisodes + nextAfter). A show with no IPTV copy, or a failed / empty split lookup, keeps
// today's answer (the next library episode in Jellyfin's order). Pure; tested in test/playerNext.test.ts.
import type { VodEpisode } from "./iptvVod.ts";
import { nextAfter, splitEpisodes, type SplitLibEp } from "./splitNext.ts";

export type LibEpisode = SplitLibEp;

/** Everything the merge needs, fetched by api/playerNext. */
export interface SplitInput {
  /** The series' episodes with placeholders (missing / unaired ones marked virtual / unaired). */
  library: readonly LibEpisode[];
  iptv: readonly { season: number; episodes: readonly VodEpisode[] }[] | null;
  libSeasons: readonly number[];
  iptvSeriesId: string;
  iptvSeriesTitle: string;
}

/** Today's answer: the library episode after the playing one. */
export interface LibNext {
  id: string;
  season: number | null;
  episode: number | null;
  name: string;
}

export type NextTarget =
  | { kind: "lib"; id: string; season: number | null; episode: number | null; name: string }
  | { kind: "iptv"; seriesId: string; seriesTitle: string; episodeId: string; season: number; episode: number; name: string; resumeAt: number };

/**
 * The episode after the playing one (season / episode). [today] = the plain library lookup; [split] = null when there is no IPTV
 * copy or the lookup failed (today's answer, exactly). Null = nothing follows (end of the whole show).
 */
export function pickNext(playing: { season: number | null; episode: number | null }, today: LibNext | null, split: SplitInput | null): NextTarget | null {
  const plain = (): NextTarget | null => (today ? { kind: "lib", ...today } : null);
  if (!split || playing.season == null || playing.episode == null) return plain();
  const eps = splitEpisodes(split.library, split.iptv, split.libSeasons);
  if (!eps.length) return plain();
  const n = nextAfter(eps, playing.season, playing.episode);
  if (!n) return null;
  if (n.lib) return { kind: "lib", id: n.lib.id, season: n.season, episode: n.episode, name: n.lib.name ?? `Episode ${n.episode}` };
  if (n.iptv) {
    const p = n.iptv.progress;
    return {
      kind: "iptv",
      seriesId: split.iptvSeriesId,
      seriesTitle: split.iptvSeriesTitle,
      episodeId: n.iptv.id,
      season: n.season,
      episode: n.episode,
      name: n.iptv.title ?? `Episode ${n.episode}`,
      resumeAt: p && !p.played && p.position > 30 ? Math.floor(p.position) : 0,
    };
  }
  return plain();
}
