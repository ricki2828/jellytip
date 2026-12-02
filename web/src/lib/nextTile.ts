// Home Next Up over a split series (part library, part IPTV): the tile is built from the server's CLAIMED next episode
// (GET /v1/me/next -> seriesNext, lib/splitNext), whichever side holds it, never from Jellyfin's NextUp alone (which knows
// nothing of IPTV and can name an episode already watched there). Pure; tested in test/nextTile.test.ts.
//
// Per series with a claim (the server's rule: first unplayed numbered episode after the most recent finished one, played on
// EITHER side; library wins when both have it; nothing left = finished):
//   library claim = Jellyfin's own next-up -> kept; another library episode -> that episode replaces it (fetched by id);
//   iptv claim    -> Jellyfin's tile is left out; the IPTV tile is the server's own `items` entry for exactly that episode
//                    (the server already drops what this person cannot play: kids / hidden channels; none is invented here);
//   finished      -> no tile. A started episode (resume point) is a Continue entry and is never touched here.
// A series with NO claim (IPTV side unknown / errored / not split) keeps the library answer as it was.
import type { ContinueEntry } from "./continue.ts";
import { dashless, type SeriesNextClaim } from "./splitNext.ts";

export interface NextItem {
  Id: string;
  SeriesId?: string;
  UserData?: { PlaybackPositionTicks?: number; Played?: boolean };
}

/** The claimed library episode as asked for by id: the item, or "missing" (the library has no such episode for this person). */
export type Resolved<I> = ReadonlyMap<string, I | "missing">;

const started = (i: NextItem) => (i.UserData?.PlaybackPositionTicks ?? 0) > 0;

/** Library episode ids to fetch: claimed library episodes that are not already Jellyfin's own next-up for that series. */
export function claimedLibraryIds(next: readonly NextItem[], claims: ReadonlyMap<string, SeriesNextClaim>): string[] {
  const out: string[] = [];
  for (const [series, c] of claims) {
    if (c.source !== "library" || !c.id) continue;
    if (next.some((i) => i.SeriesId && dashless(i.SeriesId) === series && dashless(i.Id) === dashless(c.id!))) continue;
    out.push(c.id);
  }
  return out;
}

export function settleNext<I extends NextItem>(next: readonly I[], inx: readonly ContinueEntry[], claims: ReadonlyMap<string, SeriesNextClaim>, resolved: Resolved<I> = new Map()): { next: I[]; inx: ContinueEntry[] } {
  if (!claims.size) return { next: [...next], inx: [...inx] };
  const out: I[] = [];
  const placed = new Set<string>(); // series whose claimed library episode is already in `out`
  const lookup = (id: string): I | "missing" | undefined => {
    const k = dashless(id);
    for (const [r, v] of resolved) if (dashless(r) === k) return v;
    return undefined;
  };
  const claimedItem = (series: string, c: SeriesNextClaim): I | null => {
    const r = c.id ? lookup(c.id) : undefined;
    if (!r || r === "missing") return null; // not fetched (error) or absent: nothing is invented
    if (r.UserData?.Played === true) return null; // a stale claim: never offer a watched episode
    return dashless(r.SeriesId ?? series) === series ? r : null; // must be of this series
  };
  for (const i of next) {
    const series = i.SeriesId ? dashless(i.SeriesId) : "";
    const c = series ? claims.get(series) : undefined;
    if (!c || started(i)) {
      out.push(i);
      continue;
    }
    if (c.source === "library" && c.id && dashless(c.id) === dashless(i.Id)) {
      out.push(i);
      placed.add(series);
      continue;
    }
    // Jellyfin's pick is not the real next: leave it out; a library claim takes its place in the row
    if (c.source === "library" && !placed.has(series)) {
      const r = claimedItem(series, c);
      if (r) out.push(r);
      placed.add(series);
    }
  }
  // A claimed library episode of a series Jellyfin's NextUp did not return at all
  for (const [series, c] of claims) {
    if (c.source !== "library" || placed.has(series)) continue;
    const r = claimedItem(series, c);
    if (r) out.push(r);
  }
  // IPTV entries of a claimed series: only the claimed IPTV episode itself
  const tv = inx.filter((e) => {
    const lib = e.seriesLibraryId ? claims.get(dashless(e.seriesLibraryId)) : undefined;
    return !lib || (lib.source === "iptv" && lib.id === e.id);
  });
  return { next: out, inx: tv };
}

/** The fallback when settling throws: still settled against the claims with nothing resolved (Jellyfin's pick, which may be
 *  watched on IPTV, stays out), never the raw Jellyfin list. ok = false so the answer is not remembered and is asked again. */
export function failedSettle<I extends NextItem>(next: readonly I[], inx: readonly ContinueEntry[], claims: ReadonlyMap<string, SeriesNextClaim>): { next: I[]; inx: ContinueEntry[]; ok: false } {
  return { ...settleNext(next, inx, claims), ok: false };
}
