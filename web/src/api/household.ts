// Each account's own record of one title, for "who has seen it" on a title page. Jellyfin answers this only to an administrator;
// anybody else gets nothing and the page leaves the row out. Accounts that cannot open the title are left out too.
import { getSession, HttpError, jf, qs, TICKS_PER_SECOND, type Item, type UserData } from "./jellyfin";
import { companionCall } from "./companionCall";
import { createLookupCache } from "../lib/lookupCache";
import type { HomeUser, PastWatcher } from "../lib/household";

const cache = createLookupCache<PastWatcher[]>();
if (typeof window !== "undefined") window.addEventListener("jellytip-session", () => cache.clear());

interface Account {
  Id: string;
  Name: string;
  PrimaryImageTag?: string;
  Policy?: { IsDisabled?: boolean };
}

/** Null = not allowed, or somebody's record could not be read (a row with a person missing would look complete). */
export async function homeUsers(itemId: string): Promise<HomeUser[] | null> {
  if (!getSession()?.isAdmin) return null;
  try {
    const all = (await jf<Account[]>("/Users")).filter((u) => !u.Policy?.IsDisabled);
    const got = await Promise.all(
      all.map(async (u): Promise<HomeUser | null> => {
        try {
          const it = await jf<{ UserData?: UserData }>(`/Users/${u.Id}/Items/${itemId}`);
          return { id: u.Id, name: u.Name, imageTag: u.PrimaryImageTag, data: it.UserData ?? {} };
        } catch (e) {
          if (e instanceof HttpError && (e.status === 404 || e.status === 400)) return null; // cannot open this title
          throw e;
        }
      }),
    );
    return got.filter((u) => u !== null);
  } catch {
    return null;
  }
}

/** Names the companion knows have watched it to the end, Plex included. Null when it cannot say. */
export async function watchedElsewhere(itemId: string): Promise<PastWatcher[] | null> {
  const s = getSession();
  if (!s?.isAdmin) return null;
  const got = await cache.get(s.userId, itemId, async () => {
    const a = await companionCall("GET", `v1/items/${itemId}/audience`, undefined, { timeoutMs: 20_000 });
    if (a.status !== 200) throw new Error(`audience ${a.status}`);
    const rows = (a.data as { watchedBy?: { name?: unknown; completed?: unknown; source?: unknown }[] } | null)?.watchedBy;
    return (Array.isArray(rows) ? rows : []).flatMap((r) => (r?.completed === true && typeof r.name === "string" ? [{ name: r.name, source: typeof r.source === "string" ? r.source : null }] : []));
  });
  return got ?? null;
}

export interface ShowUser {
  id: string;
  name: string;
  data: UserData;
  at: { season: number | null; episode: number | null; leftS: number | null } | null;
}

/** Everybody else's place in a show: their count, and the episode they stopped in last. The same rules as homeUsers. */
export async function showUsers(seriesId: string): Promise<ShowUser[] | null> {
  const users = await homeUsers(seriesId);
  if (!users) return null;
  try {
    return await Promise.all(
      users.map(async (u): Promise<ShowUser> => {
        if (u.id === getSession()?.userId || u.data.Played) return { id: u.id, name: u.name, data: u.data, at: null }; // yours is on the page already
        const r = await jf<{ Items?: Item[] }>(`/Users/${u.id}/Items${qs({ ParentId: seriesId, Recursive: true, IncludeItemTypes: "Episode", Filters: "IsResumable", SortBy: "DatePlayed", SortOrder: "Descending", Limit: 1 })}`);
        const e = r.Items?.[0];
        const left = e?.RunTimeTicks ? (e.RunTimeTicks - (e.UserData?.PlaybackPositionTicks ?? 0)) / TICKS_PER_SECOND : 0;
        return { id: u.id, name: u.name, data: u.data, at: e ? { season: e.ParentIndexNumber ?? null, episode: e.IndexNumber ?? null, leftS: left > 0 ? left : null } : null };
      }),
    );
  } catch {
    return null;
  }
}
