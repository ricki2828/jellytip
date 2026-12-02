// The in-player split-next lookup as a flow with injected dependencies (so the "who may ask, and what is asked" rules are tested
// in test/splitNextFlow.test.ts). Order: has IPTV? -> not a limited (kid) profile? -> series item -> IPTV series -> complete list.
// A person with no IPTV, or a limited profile, costs NO request here. Any failure = null (today's lookup stays).
import type { VodEpisode } from "./iptvVod.ts";
import { pickNext, type LibEpisode, type LibNext, type NextTarget } from "./playerNext.ts";

/** A Jellyfin user policy as far as "limited / kid" goes (the server's own test: a parental ceiling, blocked tags, no unrated). */
export interface LimitPolicy {
  MaxParentalRating?: number | null;
  BlockedTags?: readonly string[] | null;
  BlockUnratedItems?: readonly string[] | null;
}
export const isLimitedPolicy = (p: LimitPolicy | null | undefined): boolean => !!p && (p.MaxParentalRating != null || !!p.BlockedTags?.length || !!p.BlockUnratedItems?.length);

export interface FlowItem {
  Id: string;
  SeriesId?: string;
  ParentIndexNumber?: number;
  IndexNumber?: number;
  Name: string;
}
export interface FlowDeps<I extends FlowItem> {
  /** The nav's own flag (cached; no request for a person who has none). */
  hasIptv: () => Promise<boolean>;
  /** true = a limited / kid profile (or unknown: fail closed). */
  limited: () => Promise<boolean>;
  series: (seriesId: string) => Promise<{ Name: string; tmdb?: string }>;
  iptvSeries: (name: string, tmdb: string | undefined) => Promise<{ id: string; title: string; seasons?: { season: number; episodes: VodEpisode[] }[] } | null>;
  episodes: (seriesId: string) => Promise<I[]>;
  seasons: (seriesId: string) => Promise<number[]>;
  toLib: (e: I) => LibEpisode;
}
export type SplitNextAnswer<I> = { lib?: I; iptv?: Extract<NextTarget, { kind: "iptv" }> };

/** null = no answer (use today's lookup); {} = nothing follows (end of the whole show); else the library item or the IPTV target. */
export function createSplitNextFor<I extends FlowItem>(d: FlowDeps<I>) {
  return async (it: I, todayItem: I | null): Promise<SplitNextAnswer<I> | null> => {
    if (!it.SeriesId) return null;
    try {
      if (!(await d.hasIptv())) return null; // the usual case: nothing is asked
      if (await d.limited()) return null; // a kid profile: never an IPTV lookup from here
      const series = await d.series(it.SeriesId);
      const vod = await d.iptvSeries(series.Name, series.tmdb);
      if (!vod?.seasons?.length) return null;
      const [eps, libSeasons] = await Promise.all([d.episodes(it.SeriesId), d.seasons(it.SeriesId)]);
      const byId = new Map(eps.map((e) => [e.Id, e] as const));
      const today: LibNext | null = todayItem ? { id: todayItem.Id, season: todayItem.ParentIndexNumber ?? null, episode: todayItem.IndexNumber ?? null, name: todayItem.Name } : null;
      const pick = pickNext({ season: it.ParentIndexNumber ?? null, episode: it.IndexNumber ?? null }, today, { library: eps.map(d.toLib), iptv: vod.seasons, libSeasons, iptvSeriesId: vod.id, iptvSeriesTitle: vod.title });
      if (!pick) return {};
      if (pick.kind === "iptv") return { iptv: pick };
      const item = byId.get(pick.id) ?? (todayItem?.Id === pick.id ? todayItem : undefined);
      return item ? { lib: item } : null;
    } catch {
      return null;
    }
  };
}

/** What sign-in records: a policy that is absent says nothing (undefined = unknown, read once later), never "not limited". */
export const limitedFromSignIn = (p: LimitPolicy | null | undefined): boolean | undefined => (p ? isLimitedPolicy(p) : undefined);

/** The limited flag for the split lookup: the recorded value, else one policy read (kept via [keep]); a failed read or no session = limited. */
export async function resolveLimited(recorded: boolean | undefined, read: () => Promise<LimitPolicy | null | undefined>, keep: (v: boolean) => void): Promise<boolean> {
  if (typeof recorded === "boolean") return recorded;
  try {
    const p = await read();
    if (!p) return true; // the read answered with no policy: still unknown, so limited
    const v = isLimitedPolicy(p);
    keep(v);
    return v;
  } catch {
    return true;
  }
}
