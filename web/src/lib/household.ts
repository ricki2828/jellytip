// Which accounts have seen a film (pure; tested in test/household.test.ts). An account may live elsewhere: the page never says
// "at home". Two sources: each account's own fresh record in Jellyfin, and the companion's list per account, which also knows what was
// played as internet TV, logged on Letterboxd or watched on Plex. The second only ever adds "seen". Where it cannot say, neither does the page.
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
  /** What this account saw elsewhere is not known, so "Unseen" is not said. */
  unsure?: boolean;
}

/** The films one account has seen, from the companion: library ids, and TMDB ids for every source together. */
export interface SeenFilms {
  items: ReadonlySet<string>;
  tmdb: ReadonlySet<number>;
}
/** By account id. An account that is not in it could not be read. */
export type SeenElsewhere = ReadonlyMap<string, SeenFilms>;

export const plainId = (id: string): string => id.replace(/-/g, "").toLowerCase();

/** The companion's answer, kept only where it has the shape we know; accounts listed in "failed" are left out. */
export function readSeen(data: unknown): SeenElsewhere {
  const raw = data as { people?: unknown; failed?: unknown } | null;
  const people = raw?.people;
  const bad = raw?.failed;
  const failed = new Set((Array.isArray(bad) ? bad : []).filter((x) => typeof x === "string").map(plainId));
  const out = new Map<string, SeenFilms>();
  for (const p of (Array.isArray(people) ? people : []) as ({ id?: unknown; items?: unknown; tmdb?: unknown } | null)[]) {
    if (typeof p?.id !== "string" || !Array.isArray(p.items) || !Array.isArray(p.tmdb)) continue;
    const id = plainId(p.id);
    if (failed.has(id)) continue;
    out.set(id, { items: new Set(p.items.filter((x) => typeof x === "string").map(plainId)), tmdb: new Set(p.tmdb.filter((x) => typeof x === "number")) });
  }
  return out;
}

/** What the companion's list adds for one account: seen, not seen, or it cannot say. */
function elsewhereSays(list: SeenFilms | undefined, itemId: string, tmdb: number | null): "seen" | "no" | "unknown" {
  // It is up to some minutes old and also holds Jellyfin's own marks: a mark that has just been taken off is not a view elsewhere
  if (!list || !tmdb || list.items.has(plainId(itemId))) return "unknown";
  return list.tmdb.has(tmdb) ? "seen" : "no";
}

/** An account name as a first name: "sam.lee@example.org" and "sam28" are both "Sam". */
export function firstName(account: string): string {
  const raw = account.trim();
  const w = raw.split("@")[0].split(/[\s._+-]+/)[0].replace(/\d+$/, "") || raw.split("@")[0];
  return w.charAt(0).toUpperCase() + w.slice(1);
}

const TICKS_PER_MIN = 600_000_000;

/** Everyone who can open the film: you first, then who has seen it, who is part-way, and the rest by name. */
export function viewers(users: readonly HomeUser[], elsewhere: SeenElsewhere, meId: string, film: { itemId: string; tmdb: number | null; runtimeTicks: number | undefined }): Viewer[] {
  const { itemId, tmdb, runtimeTicks } = film;
  const out = users.map((u): Viewer => {
    const pos = u.data.PlaybackPositionTicks ?? 0;
    const other = u.data.Played ? "seen" : elsewhereSays(elsewhere.get(plainId(u.id)), itemId, tmdb);
    const state = other === "seen" ? "seen" : pos > 0 ? "part" : "unseen";
    const left = state === "part" && runtimeTicks && runtimeTicks > pos ? Math.max(1, Math.round((runtimeTicks - pos) / TICKS_PER_MIN)) : null;
    return { id: u.id, name: firstName(u.name), me: u.id === meId, state, leftMin: left, imageTag: u.imageTag ?? null, ...(other === "unknown" ? { unsure: true } : {}) };
  });
  const rank = { seen: 0, part: 1, unseen: 2 };
  return out.sort((a, b) => Number(b.me) - Number(a.me) || rank[a.state] - rank[b.state] || a.name.localeCompare(b.name));
}

const mins = (m: number) => (m >= 60 ? `${Math.floor(m / 60)}h ${m % 60}m` : `${m}m`);
export const viewerNote = (v: Viewer): string => (v.state === "seen" ? "Seen" : v.state === "part" ? (v.leftMin ? `${mins(v.leftMin)} left` : "Started") : v.unsure ? "" : "Unseen");
/** Null = cannot be said: what somebody without a mark saw elsewhere is not known. */
export const seenCount = (v: readonly Viewer[]): string | null => {
  if (v.some((x) => x.unsure)) return null;
  const n = v.filter((x) => x.state === "seen").length;
  return n === 0 ? "Nobody yet" : n === 1 ? "1 person" : `${n} people`;
};
