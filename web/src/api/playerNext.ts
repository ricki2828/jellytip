// In-player Up next over a split show: the merged library + IPTV answer (lib/playerNext). Every failure or a show with no IPTV
// copy answers null = "keep today's lookup" (no regression for normal shows); nothing here opens a stream or asks a provider.
import { getItem, seasons, seriesEpisodesComplete, type Item } from "./jellyfin";
import { iptvSeriesFor } from "./seasonIptv";
import { episodeStatus } from "../lib/seasonEpisodes";
import { pickNext, type LibEpisode, type NextTarget } from "../lib/playerNext";

export type SplitNextAnswer = { lib?: Item; iptv?: Extract<NextTarget, { kind: "iptv" }> };

/** null = no answer (use today's lookup); {} = nothing follows (end of the whole show); else the library Item or the IPTV target. */
export async function splitNextFor(it: Item, todayItem: Item | null): Promise<SplitNextAnswer | null> {
  if (!it.SeriesId) return null;
  try {
    const series = await getItem(it.SeriesId);
    const vod = await iptvSeriesFor(series.Name, series.ProviderIds?.Tmdb);
    if (!vod?.seasons?.length) return null; // no IPTV copy (the usual case): nothing more is asked
    const [eps, seasonList] = await Promise.all([seriesEpisodesComplete(it.SeriesId), seasons(it.SeriesId)]);
    const now = new Date();
    const library: LibEpisode[] = eps.map((e) => {
      const st = episodeStatus(e, now);
      return { id: e.Id, season: e.ParentIndexNumber ?? null, episode: e.IndexNumber ?? null, name: e.Name, played: !!e.UserData?.Played, positionTicks: e.UserData?.PlaybackPositionTicks ?? 0, virtual: st !== "present", unaired: st === "unaired" };
    });
    const byId = new Map(eps.map((e) => [e.Id, e] as const));
    const pick = pickNext(
      { season: it.ParentIndexNumber ?? null, episode: it.IndexNumber ?? null },
      todayItem ? { id: todayItem.Id, season: todayItem.ParentIndexNumber ?? null, episode: todayItem.IndexNumber ?? null, name: todayItem.Name } : null,
      { library, iptv: vod.seasons, libSeasons: seasonList.flatMap((s) => (s.IndexNumber != null ? [s.IndexNumber] : [])), iptvSeriesId: vod.id, iptvSeriesTitle: vod.title },
    );
    if (!pick) return {};
    if (pick.kind === "iptv") return { iptv: pick };
    const item = byId.get(pick.id) ?? (todayItem?.Id === pick.id ? todayItem : undefined);
    return item ? { lib: item } : null;
  } catch {
    return null; // any failure: today's lookup stays
  }
}
