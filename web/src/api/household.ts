// Each account's own record of one title, for "who has seen it" on a title page. Jellyfin answers this only to an administrator;
// anybody else gets nothing and the page leaves the row out. Accounts that cannot open the title are left out too.
import { getSession, HttpError, jf, qs, TICKS_PER_SECOND, type Item, type UserData } from "./jellyfin";
import { companionCall } from "./companionCall";
import { plainId, readSeen, type HomeUser, type SeenElsewhere, type SeenFilms } from "../lib/household";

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

/** The companion answers for this many accounts at once. */
const ASK = 12;

/** What each account has seen anywhere, internet TV, Letterboxd and Plex included. An account that could not be read is not in it. */
export async function seenElsewhere(userIds: readonly string[]): Promise<SeenElsewhere> {
  const out = new Map<string, SeenFilms>();
  if (!getSession()?.isAdmin) return out;
  const parts = Array.from({ length: Math.ceil(userIds.length / ASK) }, (_, i) => userIds.slice(i * ASK, (i + 1) * ASK));
  await Promise.all(
    parts.map(async (ids) => {
      try {
        const a = await companionCall("GET", `v1/household/seen${qs({ users: ids.map(plainId).join(",") })}`, undefined, { timeoutMs: 20_000 });
        if (a.status === 200) for (const [id, films] of readSeen(a.data)) out.set(id, films);
      } catch {
        // not known
      }
    }),
  );
  return out;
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
