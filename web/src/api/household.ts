// Each account's own record of one title, for "who has seen it" on a title page. Jellyfin answers this only to an administrator;
// anybody else gets nothing and the page leaves the row out. Accounts that cannot open the title are left out too.
import { getSession, HttpError, jf, type UserData } from "./jellyfin";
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
