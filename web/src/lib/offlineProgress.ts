// The offline watch-progress queue belongs to the person who watched (pure; tested in web/test/offlineProgress.test.ts):
// one person's positions are never pushed to, or read by, another person on the same device.
export interface OwnedProgress {
  uid?: string;
  itemId: string;
}

/** Entries to push for `uid`; entries from before owners were recorded (no uid) belong to nobody and are dropped; other people's stay. */
export function partitionProgress<T extends OwnedProgress>(entries: readonly T[], uid: string | null | undefined): { mine: T[]; drop: T[] } {
  const mine: T[] = [];
  const drop: T[] = [];
  for (const e of entries) {
    if (!e.uid) drop.push(e);
    else if (uid && e.uid === uid) mine.push(e);
  }
  return { mine, drop };
}

/** A recorded position is readable only by the person who recorded it. */
export const readableBy = (e: OwnedProgress | null | undefined, uid: string | null | undefined): boolean => !!e && !!e.uid && !!uid && e.uid === uid;
