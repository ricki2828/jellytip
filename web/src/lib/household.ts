// Which accounts have seen a title (pure; tested in test/household.test.ts). An account may live elsewhere: the page never says "at home". Two sources: each account's own record in Jellyfin, and the
// companion's list, which also knows what was watched on Plex before. The second only ever adds "seen".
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
}

/** An account name as a first name: "sam.lee@example.org" and "sam28" are both "Sam". */
export function firstName(account: string): string {
  const raw = account.trim();
  const w = raw.split("@")[0].split(/[\s._+-]+/)[0].replace(/\d+$/, "") || raw.split("@")[0];
  return w.charAt(0).toUpperCase() + w.slice(1);
}

const TICKS_PER_MIN = 600_000_000;

/** Everyone who can open the title: you first, then who has seen it, who is part-way, and the rest by name. */
export function viewers(users: readonly HomeUser[], seenElsewhere: readonly string[], meId: string, runtimeTicks: number | undefined): Viewer[] {
  const elsewhere = new Set(seenElsewhere.map((n) => firstName(n).toLowerCase()));
  const names = users.map((u) => firstName(u.name));
  const out = users.map((u, i): Viewer => {
    // Two accounts with the same first name: a name alone cannot tell whose old record it is
    const alone = names.filter((n) => n.toLowerCase() === names[i].toLowerCase()).length === 1;
    const pos = u.data.PlaybackPositionTicks ?? 0;
    const state = u.data.Played || (alone && elsewhere.has(names[i].toLowerCase())) ? "seen" : pos > 0 ? "part" : "unseen";
    const left = state === "part" && runtimeTicks && runtimeTicks > pos ? Math.max(1, Math.round((runtimeTicks - pos) / TICKS_PER_MIN)) : null;
    return { id: u.id, name: names[i], me: u.id === meId, state, leftMin: left, imageTag: u.imageTag ?? null };
  });
  const rank = { seen: 0, part: 1, unseen: 2 };
  return out.sort((a, b) => Number(b.me) - Number(a.me) || rank[a.state] - rank[b.state] || a.name.localeCompare(b.name));
}

const mins = (m: number) => (m >= 60 ? `${Math.floor(m / 60)}h ${m % 60}m` : `${m}m`);
export const viewerNote = (v: Viewer): string => (v.state === "seen" ? "Seen" : v.state === "part" ? (v.leftMin ? `${mins(v.leftMin)} left` : "Started") : "Unseen");
export const seenCount = (v: readonly Viewer[]): string => {
  const n = v.filter((x) => x.state === "seen").length;
  return n === 0 ? "Nobody yet" : n === 1 ? "1 person" : `${n} people`;
};
