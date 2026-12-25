// In-player "Up next" over a SPLIT show (part library, part IPTV). One rule with the series page and the Next Up row: the merged
// episode list of lib/splitNext (splitEpisodes + nextAfter). A show with no IPTV copy, or a failed / empty split lookup, keeps
// today's answer (the next library episode in Jellyfin's order). Pure; tested in test/playerNext.test.ts.
import { iptvEpisodeLength } from "./epLength.ts";
import type { VodEpisode } from "./iptvVod.ts";
import { iptvResumeAt, nextAfter, splitEpisodes, type SplitLibEp } from "./splitNext.ts";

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
  | { kind: "iptv"; seriesId: string; seriesTitle: string; episodeId: string; season: number; episode: number; name: string; length: string | null; resumeAt: number };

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
    return {
      kind: "iptv",
      seriesId: split.iptvSeriesId,
      seriesTitle: split.iptvSeriesTitle,
      episodeId: n.iptv.id,
      season: n.season,
      episode: n.episode,
      name: n.iptv.title ?? `Episode ${n.episode}`,
      length: iptvEpisodeLength(n.iptv),
      resumeAt: iptvResumeAt(n.iptv),
    };
  }
  return plain();
}

/**
 * What the end of an episode does. A library next (or a channel chain) advances by itself as it always has; an IPTV next WAITS for
 * a press (one-connection rule: no provider stream opens without a person's press); nothing next = leave the player.
 */
export function endAction(next: { lib: boolean; iptv: boolean; channel: boolean }): "advance" | "wait" | "exit" {
  if (next.lib || next.channel) return "advance";
  return next.iptv ? "wait" : "exit";
}
