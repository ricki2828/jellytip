// Play / Watch on Search's best match: a film plays, a show plays the episode this person is up to (or the one the words named).
import { seriesEpisodesComplete, seasons } from "../api/jellyfin";
import { resolveSeasonEpisode } from "../api/searchTask";
import { seriesNextFor, vodItem } from "../api/iptv";
import { iptvSeriesPrimary, resumeAt } from "../lib/iptvSeries";
import { targetPath } from "../lib/iptvPlay";
import { vodPath } from "../lib/iptvVod";
import type { EpisodeHit } from "../lib/searchPage";
import type { SearchEntry } from "../lib/search";
import { episodeStatus } from "../lib/seasonEpisodes";
import { seriesPrimary, splitEpisodes } from "../lib/splitNext";

/** The page of a title. */
export const titlePath = (e: SearchEntry): string => (e.source === "iptv" ? `${vodPath(e.iptvId!)}${e.season != null ? `&season=${e.season}` : ""}` : `/item/${e.id}`);

const seasonPath = async (showId: string, season: number): Promise<string> => {
  const s = (await seasons(showId).catch(() => [])).find((x) => x.IndexNumber === season);
  return s ? `/item/${showId}?season=${s.Id}` : `/item/${showId}`;
};
/** A show at a season: an episode that was found, or "storm watch season 2". */
export const showAtSeason = (source: "library" | "iptv", showId: string, season: number): Promise<string> =>
  source === "iptv" ? Promise.resolve(`${vodPath(showId)}&season=${season}`) : seasonPath(showId, season);
export const episodePath = (ep: EpisodeHit): Promise<string> => showAtSeason(ep.source, ep.showId, ep.season);
/** The show of an episode, when its season can't be found in time. */
export const showPath = (ep: EpisodeHit): string => (ep.source === "iptv" ? vodPath(ep.showId) : `/item/${ep.showId}`);

const named = (e: SearchEntry) => `&t=${encodeURIComponent(e.title)}`;
/** Where the button goes when working it out takes too long: an IPTV film plays (from the start), anything else opens its page. */
export const quickPathOf = (e: SearchEntry): string => (e.source === "iptv" && e.kind === "film" ? `${targetPath({ vod: e.iptvId })}${named(e)}` : titlePath(e));

/** Where the button goes. When the episode can't be worked out, the show's page. */
export async function playPathOf(e: SearchEntry): Promise<string> {
  const t = named(e);
  if (e.source === "library") {
    if (e.kind === "film") return `/play/${e.id}`;
    if (e.season != null) {
      const it = e.episode != null ? await resolveSeasonEpisode(e.id!, e.season, e.episode).catch(() => null) : null;
      return it ? `/play/${it.Id}` : seasonPath(e.id!, e.season);
    }
    const [eps, claim] = await Promise.all([seriesEpisodesComplete(e.id!).catch(() => []), seriesNextFor(e.id!).catch(() => null)]);
    if (claim?.source === "iptv") return titlePath(e); // the next episode is on IPTV: the show's page has the right button
    const now = new Date();
    const lib = eps.map((x) => {
      const st = episodeStatus(x, now);
      return { id: x.Id, season: x.ParentIndexNumber ?? null, episode: x.IndexNumber ?? null, played: !!x.UserData?.Played, positionTicks: x.UserData?.PlaybackPositionTicks ?? 0, virtual: st !== "present", unaired: st === "unaired" };
    });
    const next = seriesPrimary(splitEpisodes(lib, null, []), claim)?.ep.lib;
    return next ? `/play/${next.id}` : titlePath(e);
  }
  const a = await vodItem(e.iptvId!);
  const d = a.status === 200 ? a.data : null;
  if (e.kind === "film") {
    const at = resumeAt(d?.progress);
    return `${targetPath({ vod: e.iptvId })}${t}${at ? `&resume=${at}` : ""}`;
  }
  if (e.season != null && e.episode == null) return titlePath(e);
  const ep = e.season != null ? d?.seasons?.find((s) => s.season === e.season)?.episodes.find((x) => x.episode === e.episode) : iptvSeriesPrimary(d?.seasons)?.ep.iptv;
  if (!ep) return titlePath(e);
  const at = resumeAt(ep.progress);
  return `${targetPath({ series: e.iptvId, episode: ep.id })}${t}${at ? `&resume=${at}` : ""}`;
}
