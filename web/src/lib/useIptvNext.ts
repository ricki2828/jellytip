// The next IPTV episode for the credits button: one GET of the series' season list (the series page's own request), made only once
// the episode has a credits part and never on a channel. Any failure (not just a 404) = null = the button seeks as before.
import { useEffect, useState } from "react";
import { vodItem } from "../api/iptv";
import { iptvNextAfter, iptvNextPath, wantsNextLookup, type IptvNext } from "./iptvNext";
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
    vodItem(series).then(
      (a) => {
        if (!alive) return;
        const n: IptvNext | null = a.status === 200 && a.data ? iptvNextAfter(a.data.seasons, target.episode) : null;
        setGot({ key, path: n && a.data ? iptvNextPath(series, a.data.title, n) : null });
      },
      () => undefined,
    );
    return () => {
      alive = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key]);
  return got && got.key === key ? got.path : null;
}
