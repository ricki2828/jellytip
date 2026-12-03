// In-player Up next over a split show: the merged library + IPTV answer (lib/playerNext, flow + gates in lib/splitNextFlow).
// A person with no IPTV or a limited (kid) profile asks nothing; any failure answers null = "keep today's lookup".
import { getItem, getItems, getSession, jf, patchSession, seasons, seriesEpisodesComplete, type Item } from "./jellyfin";
import { hasLiveTv } from "./iptv";
import { iptvSeriesFor } from "./seasonIptv";
import { episodeStatus } from "../lib/seasonEpisodes";
import type { SplitLibEp } from "../lib/splitNext";
import { createSplitNextFor, resolveLimited, type LimitPolicy, type SplitNextAnswer } from "../lib/splitNextFlow";

export type { SplitNextAnswer };

/** Limited / kid profile: recorded at sign-in (Session.limited); a session without it reads the policy once and keeps it. Unknown = limited (fail closed). */
export async function limited(): Promise<boolean> {
  const s = getSession();
  if (!s) return true;
  return resolveLimited(
    s.limited,
    async () => (await jf<{ Policy?: LimitPolicy }>(`/Users/${encodeURIComponent(s.userId)}`)).Policy,
    (v) => void patchSession({ token: s.token, userId: s.userId }, { limited: v }),
  );
}

const toLibEp = (e: Item): SplitLibEp => {
  const st = episodeStatus(e, new Date());
  return { id: e.Id, season: e.ParentIndexNumber ?? null, episode: e.IndexNumber ?? null, name: e.Name, played: !!e.UserData?.Played, positionTicks: e.UserData?.PlaybackPositionTicks ?? 0, virtual: st !== "present", unaired: st === "unaired" };
};

const splitFor = createSplitNextFor<Item>({
  hasIptv: () => hasLiveTv(),
  limited,
  series: async (id) => {
    const s = await getItem(id);
    return { Name: s.Name, tmdb: s.ProviderIds?.Tmdb };
  },
  iptvSeries: (name, tmdb) => iptvSeriesFor(name, tmdb),
  episodes: (id) => seriesEpisodesComplete(id),
  seasons: async (id) => (await seasons(id)).flatMap((s) => (s.IndexNumber != null ? [s.IndexNumber] : [])),
  toLib: toLibEp,
});

/**
 * The library's copy of a show by its TMDB id, as lib/playerNext's merge takes it (episodes with placeholders + season numbers).
 * Null = no library copy or any failure (the caller keeps IPTV only).
 */
export async function libraryCopyByTmdb(tmdbId: number): Promise<{ episodes: SplitLibEp[]; seasons: number[] } | null> {
  try {
    const r = await getItems({ IncludeItemTypes: "Series", Recursive: true, Fields: "ProviderIds", EnableUserData: false, AnyProviderIdEquals: `tmdb.${tmdbId}`, Limit: 5 });
    const hit = r.Items.find((it) => Number(it.ProviderIds?.Tmdb ?? it.ProviderIds?.tmdb) === tmdbId);
    if (!hit) return null;
    const [eps, ss] = await Promise.all([seriesEpisodesComplete(hit.Id), seasons(hit.Id)]);
    return { episodes: eps.map(toLibEp), seasons: ss.flatMap((s) => (s.IndexNumber != null ? [s.IndexNumber] : [])) };
  } catch {
    return null;
  }
}

export const splitNextFor = (it: Item, todayItem: Item | null) => splitFor(it, todayItem);
