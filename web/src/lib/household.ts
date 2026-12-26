// Which accounts have seen a title (pure; tested in test/household.test.ts). An account may live elsewhere: the page never says "at home". Two sources: each account's own record in Jellyfin, and the
// companion's list, which also knows what was watched on Plex before. The second only ever adds "seen". A name no
// account matches is not shown: it may be one of these accounts under another name, so it only makes the unseen ones unsure.
import type { UserData } from "../api/jellyfin.ts";

export interface HomeUser {
  id: string;
  /** The account's name; may be an email address, which is never shown. */
  name: string;
  imageTag?: string | null;
  data: UserData;
}

export interface Viewer {
  id: string;
  name: string;
  me: boolean;
  state: "seen" | "part" | "unseen";
  /** Minutes left, when part-way and the length is known. */
  leftMin: number | null;
  imageTag: string | null;
  /** The older records name somebody no account could be matched to: this account may be them, so "Unseen" is not said. */
  unsure?: boolean;
}

/** Somebody the companion's list names as having watched it to the end. */
export interface PastWatcher {
  name: string;
  source: string | null;
}

/** An account name as a first name: "sam.lee@example.org" and "sam28" are both "Sam". */
export function firstName(account: string): string {
  const raw = account.trim();
  const w = raw.split("@")[0].split(/[\s._+-]+/)[0].replace(/\d+$/, "") || raw.split("@")[0];
  return w.charAt(0).toUpperCase() + w.slice(1);
}

const TICKS_PER_MIN = 600_000_000;

/** Everyone who can open the title: you first, then who has seen it, who is part-way, and the rest by name. */
export function viewers(users: readonly HomeUser[], past: readonly PastWatcher[], meId: string, runtimeTicks: number | undefined): Viewer[] {
  const names = users.map((u) => firstName(u.name));
  const low = (s: string) => s.trim().toLowerCase();
  // Jellyfin's own rows there are copies of the accounts' records, up to an hour old: the fresh record decides
  const rows = past.filter((p) => p.source !== "jellyfin" && p.name.trim());
  // Whose row it is: the account's whole name, or its first name when the row is only that and no other account shares it
  const owner = (p: PastWatcher): number => {
    const whole = users.findIndex((u) => low(u.name) === low(p.name));
    if (whole >= 0) return whole;
    const same = names.flatMap((n, i) => (low(n) === low(p.name) ? [i] : []));
    return same.length === 1 ? same[0] : -1;
  };
  const owners = rows.map(owner);
  const elsewhere = new Set(owners);
  const strangers = rows.filter((_, i) => owners[i] < 0);
  const out = users.map((u, i): Viewer => {
    const pos = u.data.PlaybackPositionTicks ?? 0;
    const state = u.data.Played || elsewhere.has(i) ? "seen" : pos > 0 ? "part" : "unseen";
    const left = state === "part" && runtimeTicks && runtimeTicks > pos ? Math.max(1, Math.round((runtimeTicks - pos) / TICKS_PER_MIN)) : null;
    return { id: u.id, name: names[i], me: u.id === meId, state, leftMin: left, imageTag: u.imageTag ?? null, ...(state === "unseen" && strangers.length ? { unsure: true } : {}) };
  });
  const rank = { seen: 0, part: 1, unseen: 2 };
  return out.sort((a, b) => Number(b.me) - Number(a.me) || rank[a.state] - rank[b.state] || a.name.localeCompare(b.name));
}

const mins = (m: number) => (m >= 60 ? `${Math.floor(m / 60)}h ${m % 60}m` : `${m}m`);
export const viewerNote = (v: Viewer): string => (v.state === "seen" ? "Seen" : v.state === "part" ? (v.leftMin ? `${mins(v.leftMin)} left` : "Started") : v.unsure ? "" : "Unseen");
/** Null = cannot be said: somebody has seen it and it may be one of the accounts without a mark. */
export const seenCount = (v: readonly Viewer[]): string | null => {
  if (v.some((x) => x.unsure)) return null;
  const n = v.filter((x) => x.state === "seen").length;
  return n === 0 ? "Nobody yet" : n === 1 ? "1 person" : `${n} people`;
};
