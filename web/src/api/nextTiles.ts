// Home / Pick for tonight Next Up over split series: Jellyfin's next-up episodes settled against the server's claimed next
// (lib/nextTile). A claimed library episode that Jellyfin's NextUp did not return is fetched by id, as the caller (one call).
// ok = false when that fetch FAILED (not when an episode is simply absent): the caller doesn't remember the answer and asks again.
import { getItems, type Item } from "./jellyfin";
import { claimedLibraryIds, settleNext, type Resolved } from "../lib/nextTile";
import type { ContinueEntry } from "../lib/continue";
import type { SeriesNextClaim } from "../lib/splitNext";

const MAX_IDS = 20;

export async function settleNextTiles(next: readonly Item[], inx: readonly ContinueEntry[], claims: ReadonlyMap<string, SeriesNextClaim>): Promise<{ next: Item[]; inx: ContinueEntry[]; ok: boolean }> {
  const need = claimedLibraryIds(next, claims).slice(0, MAX_IDS);
  let resolved: Resolved<Item> = new Map();
  let ok = true;
  if (need.length) {
    try {
      const r = await getItems({ Ids: need.join(","), IncludeItemTypes: "Episode" });
      const got = new Map(r.Items.map((i) => [i.Id.replace(/-/g, "").toLowerCase(), i] as const));
      resolved = new Map(need.map((id) => [id, got.get(id.replace(/-/g, "").toLowerCase()) ?? ("missing" as const)] as const));
    } catch {
      ok = false; // Jellyfin's own pick stays out (it may be watched on IPTV); asked again with the shared backoff
    }
  }
  return { ...settleNext(next, inx, claims, resolved), ok };
}
