// Home hero follows the focused tile. When the Continue tile it followed goes away (the settled Next Up replaced Jellyfin's
// pick, which may be watched on IPTV) it moves to the new first tile, else to a title already at hand, else nothing (never
// the vanished episode). A title from another row, or a tile still present, is never moved. Pure; test/heroFollow.test.ts.
export function heroAfter<I extends { Id: string }>(followed: I | null, previous: ReadonlySet<string>, now: readonly I[], atHand: I | null): I | null {
  if (!followed) return now[0] ?? null;
  const vanished = previous.has(followed.Id) && !now.some((i) => i.Id === followed.Id);
  return vanished ? now[0] ?? atHand ?? null : followed;
}
