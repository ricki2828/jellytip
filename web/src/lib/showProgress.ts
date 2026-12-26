// How far somebody is in a show, for the series page (pure; tested in test/showProgress.test.ts).

export interface EpLeft {
  played: boolean;
  /** Length in seconds; null = not known. */
  seconds: number | null;
  /** Seconds in, when started. */
  position: number;
}

export interface Watcher {
  key: string;
  name: string;
  me: boolean;
  note: string;
}

const mins = (s: number): string => {
  const m = Math.max(1, Math.round(s / 60));
  return m >= 60 ? `${Math.floor(m / 60)}h${m % 60 ? ` ${m % 60}m` : ""}` : `${m}m`;
};

/** "3 of 6 watched (2h 23m left)". The time only when every length left is known; null = not started, or no episodes. */
export function ownProgress(eps: readonly EpLeft[]): string | null {
  const seen = eps.filter((e) => e.played).length;
  const left = eps.filter((e) => !e.played);
  if (!eps.length || (!seen && !left.some((e) => e.position > 0))) return null;
  if (!left.length) return `all ${eps.length} watched`;
  const known = left.every((e) => e.seconds != null && e.seconds > 0);
  const secs = known ? left.reduce((n, e) => n + Math.max(0, e.seconds! - e.position), 0) : 0;
  return `${seen} of ${eps.length} watched${secs ? ` (${mins(secs)} left)` : ""}`;
}

/** Somebody else: the started episode says most ("18m left on E3"), then the count. Null = nothing watched: not named. */
export function otherProgress(o: { files: number; unplayed: number | undefined; played: boolean; at: { season: number | null; episode: number | null; leftS: number | null } | null; seasons: number }): string | null {
  if (o.played) return "watched it all";
  if (o.at?.episode != null) {
    const ep = o.seasons > 1 && o.at.season != null ? `S${o.at.season} E${o.at.episode}` : `E${o.at.episode}`;
    return o.at.leftS ? `${mins(o.at.leftS)} left on ${ep}` : `started ${ep}`;
  }
  const seen = o.unplayed == null ? 0 : o.files - o.unplayed;
  return seen > 0 && o.files > 0 ? `${seen} of ${o.files} watched` : null;
}

/** "6 episodes · 4h 43m total"; the total only when every length is known. */
export function seasonFacts(seconds: readonly (number | null)[]): string {
  const n = seconds.length;
  const known = n > 0 && seconds.every((s) => s != null && s > 0);
  return [`${n} episode${n === 1 ? "" : "s"}`, known ? `${mins(seconds.reduce<number>((a, s) => a + s!, 0))} total` : null].filter(Boolean).join(" · ");
}

/** A long season opens on its first dozen, or far enough to show the next episode and the row after it. */
export const firstShown = (total: number, next: number): number => (total <= 15 ? total : Math.min(total, Math.max(12, next + 4)));
