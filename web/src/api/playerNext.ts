// In-player Up next over a split show: the merged library + IPTV answer (lib/playerNext, flow + gates in lib/splitNextFlow).
// A person with no IPTV or a limited (kid) profile asks nothing; any failure answers null = "keep today's lookup".
import { getItem, getSession, jf, patchSession, seasons, seriesEpisodesComplete, type Item } from "./jellyfin";
import { hasLiveTv } from "./iptv";
import { iptvSeriesFor } from "./seasonIptv";
import { episodeStatus } from "../lib/seasonEpisodes";
import { createSplitNextFor, isLimitedPolicy, type LimitPolicy, type SplitNextAnswer } from "../lib/splitNextFlow";

export type { SplitNextAnswer };

/** Limited / kid profile: recorded at sign-in (Session.limited); a session from before that reads the policy once and keeps it. Unknown = limited (fail closed). */
async function limited(): Promise<boolean> {
  const s = getSession();
  if (!s) return true;
  if (typeof s.limited === "boolean") return s.limited;
  try {
    const u = await jf<{ Policy?: LimitPolicy }>(`/Users/${encodeURIComponent(s.userId)}`);
    const v = isLimitedPolicy(u.Policy);
    patchSession({ token: s.token, userId: s.userId }, { limited: v });
    return v;
  } catch {
    return true;
  }
}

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
  toLib: (e) => {
    const st = episodeStatus(e, new Date());
    return { id: e.Id, season: e.ParentIndexNumber ?? null, episode: e.IndexNumber ?? null, name: e.Name, played: !!e.UserData?.Played, positionTicks: e.UserData?.PlaybackPositionTicks ?? 0, virtual: st !== "present", unaired: st === "unaired" };
  },
});

export const splitNextFor = (it: Item, todayItem: Item | null) => splitFor(it, todayItem);
