// The next IPTV episode for the credits button: one GET of the series' season list (the series page's own request, plus the library's copy when the title has a TMDB id), made only once
// the episode has a credits part and never on a channel. Any failure (not just a 404) = null = the button seeks as before.
import { useEffect, useState } from "react";
import { vodItem } from "../api/iptv";
import { libraryCopyByTmdb, limited } from "../api/playerNext";
import { iptvNextRoute, wantsNextLookup } from "./iptvNext";
import type { PlayTarget } from "./iptvPlay";
import type { SkipSeg } from "./skipParts";

/** The route to the next episode, or null. Only a press may use it. */
export function useIptvNextPath(target: PlayTarget, skip: readonly SkipSeg[] | null | undefined, enabled: boolean): string | null {
  const ask = enabled && wantsNextLookup(target, skip);
  const key = ask ? `${target.series}|${target.episode}` : null;
  const [got, setGot] = useState<{ key: string; path: string | null } | null>(null);
  useEffect(() => {
    if (!key || !target.series) return;
    let alive = true;
    const series = target.series;
    void (async () => {
      try {
        // The same gate as the player's split lookup: a limited / kid profile (or unknown) asks nothing and keeps today's seek
        if (await limited()) return setGot({ key, path: null });
        if (!alive) return;
        const a = await vodItem(series);
        if (!alive) return;
        if (a.status !== 200 || !a.data) return setGot({ key, path: null });
        // The library's copy wins a slot it has (then the library player plays it); no copy / a failed lookup = IPTV only
        const lib = a.data.tmdbId ? await libraryCopyByTmdb(a.data.tmdbId) : null;
        if (!alive) return;
        setGot({ key, path: iptvNextRoute(series, a.data.title, target.episode, a.data.seasons, lib) });
      } catch {
        /* today's behaviour */
      }
    })();
    return () => {
      alive = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key]);
  return got && got.key === key ? got.path : null;
}
