// Home videos stay out of Continue Watching and Pick for tonight (TV LatestNextUpService.getResume + JellytipHomeMovies).
// A library is a home-videos one by its CollectionType, never by id or name. Pure rules here, tested in web/test/homeVideos.test.ts.

/** Cap on part-watched ids read per home-videos library (TV HOME_RESUME_CAP). */
export const HOME_RESUME_CAP = 500;

export function isHomeVideos(collectionType: unknown): boolean {
  return typeof collectionType === "string" && collectionType.toLowerCase() === "homevideos";
}

/** Ids of the home-videos libraries in a /UserViews answer. */
export function homeVideoLibraryIds(views: ReadonlyArray<{ Id?: string; CollectionType?: string }> | undefined | null): string[] {
  const out: string[] = [];
  for (const v of views ?? []) if (v && v.Id && isHomeVideos(v.CollectionType)) out.push(v.Id);
  return out;
}

/** Resume items without the home-videos ones, capped at `limit` (the request asked for limit + ids.size so the cap still fills). */
export function withoutHomeVideos<T extends { Id: string }>(items: readonly T[], homeIds: ReadonlySet<string>, limit: number): T[] {
  const kept = homeIds.size ? items.filter((i) => !homeIds.has(i.Id.toLowerCase()) && !homeIds.has(i.Id)) : items.slice();
  return kept.slice(0, limit);
}

/** Normalised id set (ids compare case-insensitively; Jellyfin returns them as 32 hex chars). */
export function idSet(ids: Iterable<string>): Set<string> {
  const s = new Set<string>();
  for (const i of ids) s.add(i.toLowerCase());
  return s;
}
