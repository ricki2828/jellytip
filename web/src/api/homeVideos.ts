// Home Movies calls (Jellyfin, the person's own token): their views (to find a home-videos library), a folder's children, and the
// photo list a slideshow pages through. New file on purpose: api/jellyfin.ts is another lane's. Home videos stay out of Continue
// Watching and add no searchable types (api/jellyfin.ts / the sport lane did the Continue part).
import { useEffect, useState } from "react";
import { getItems, jf, uid, type Item } from "./jellyfin";
import { afterStartup } from "../lib/startup";
import { backoffMs, classifyStatus } from "../lib/retry";
import { statusOf } from "../lib/loadError";
import { BROWSE_SORT, FOLDER_MAX, FOLDER_PAGE, navEntries, slideshowIndex, type ViewLike } from "../lib/homeMovies";

// ---------- views: cached per person, one request in flight, a failure is never remembered ----------

let cache: { uid: string; views: ViewLike[] } | null = null;
let inflight: { uid: string; p: Promise<ViewLike[]> } | null = null;

export function loadViews(): Promise<ViewLike[]> {
  const u = uid();
  if (!u) return Promise.resolve([]);
  if (cache?.uid === u) return Promise.resolve(cache.views);
  if (inflight?.uid === u) return inflight.p;
  const p = jf<{ Items?: ViewLike[] }>(`/Users/${u}/Views`)
    .then((r) => {
      const views = (r.Items ?? []).filter((v) => v && typeof v.Id === "string");
      if (uid() === u) cache = { uid: u, views };
      return views;
    })
    .finally(() => {
      if (inflight?.p === p) inflight = null;
    });
  inflight = { uid: u, p };
  return p;
}

if (typeof window !== "undefined") {
  window.addEventListener("jellytip-session", () => {
    cache = null;
    inflight = null;
  });
}

/** Resolves at once when the tab is visible, else when it next becomes visible. */
export const whenVisible = (): Promise<void> =>
  typeof document === "undefined" || !document.hidden
    ? Promise.resolve()
    : new Promise((res) => {
        const on = () => {
          if (document.hidden) return;
          document.removeEventListener("visibilitychange", on);
          res();
        };
        document.addEventListener("visibilitychange", on);
      });

/**
 * Nav: one entry per home-videos library, [] until known or when there is none. Cleared on a profile switch; an answer for a
 * person who has since gone is dropped. A failed lookup retries with backoff (5 s doubling to 5 min, paused while the tab is
 * hidden, never remembered); only a 404 means "none".
 */
export function useHomeMovieEntries(): { id: string; label: string }[] {
  const [entries, setEntries] = useState<{ id: string; label: string }[]>([]);
  useEffect(() => {
    let alive = true;
    let gen = 0;
    let timer: number | undefined;
    const run = () => {
      const mine = ++gen;
      const u = uid();
      window.clearTimeout(timer);
      setEntries([]);
      let failures = 0;
      const attempt = () => {
        void afterStartup()
          .then(whenVisible)
          .then(loadViews)
          .then(
            (v) => {
              if (alive && mine === gen && uid() === u) setEntries(navEntries(v));
            },
            (e) => {
              if (!alive || mine !== gen || uid() !== u) return;
              if (classifyStatus(statusOf(e)) === "missing") return; // 404: this server has no such thing
              failures++;
              timer = window.setTimeout(attempt, backoffMs(failures));
            },
          );
      };
      attempt();
    };
    run();
    window.addEventListener("jellytip-session", run);
    return () => {
      alive = false;
      window.clearTimeout(timer);
      window.removeEventListener("jellytip-session", run);
    };
  }, []);
  return entries;
}

// ---------- browse ----------

const PAGE_FIELDS = { Fields: "PrimaryImageAspectRatio", EnableUserData: true } as const;

const FOLDER_TTL_MS = 10 * 60_000;
export interface FolderMemo {
  items: Item[];
  title: string | null;
}
const folders = new Map<string, { uid: string; at: number } & FolderMemo>();
if (typeof window !== "undefined") window.addEventListener("jellytip-session", () => folders.clear());

/** What a folder showed last time (this person, under 10 min), name included: Back paints it with no request and no wrong-name flash. */
export function peekFolder(parentId: string): FolderMemo | null {
  const m = folders.get(parentId);
  return m && m.uid === uid() && Date.now() - m.at < FOLDER_TTL_MS ? { items: m.items, title: m.title } : null;
}

/** Forget a folder (a video was opened from it: its progress bars must be fresh after Back). */
export const forgetFolder = (parentId: string): void => void folders.delete(parentId);

/**
 * A folder's children in TV's order (SortName ascending): folders, videos and photos, paged until the end, with its name (best
 * effort: a failed name lookup is just no title). Only a read of the list is remembered.
 */
export async function loadFolder(parentId: string): Promise<FolderMemo> {
  const u = uid();
  const [items, title] = await Promise.all([readFolder(parentId), oneItem(parentId).then((i) => i.Name || null, () => null)]);
  const memo = { items, title };
  if (uid() === u) folders.set(parentId, { uid: u, at: Date.now(), ...memo });
  return memo;
}

async function readFolder(parentId: string): Promise<Item[]> {
  const out: Item[] = [];
  while (out.length < FOLDER_MAX) {
    const r = await getItems({ ParentId: parentId, ...BROWSE_SORT, ...PAGE_FIELDS, StartIndex: out.length, Limit: FOLDER_PAGE });
    out.push(...r.Items);
    if (r.Items.length < FOLDER_PAGE) break;
  }
  return out;
}

export async function oneItem(id: string): Promise<Item> {
  return jf<Item>(`/Users/${uid()}/Items/${id}`);
}

const photoPage = (parentId: string, start: number, limit: number) =>
  getItems({ ParentId: parentId, IncludeItemTypes: "Photo", ...BROWSE_SORT, Fields: "", EnableUserData: false, EnableImages: false, StartIndex: start, Limit: limit }).then((r) => r.Items);

/**
 * The slideshow: the folder's photos (ids, in grid order) and where `startId` is, paged like the TV (stops at the page that has it;
 * a failed lookup starts at the first photo). The remaining pages load quietly and call `onMore` with the full list; that loop stops
 * the moment `isAlive` says the slideshow is gone and waits while the tab is hidden. A folder with no photos is `{ ids: [] }`; a
 * failed first page is a rejection.
 */
export async function openSlideshow(parentId: string, startId: string, onMore: (all: string[]) => void, isAlive: () => boolean): Promise<{ ids: string[]; index: number }> {
  const seen: string[] = [];
  let index = 0;
  let failed = false;
  try {
    index = await slideshowIndex<Item>({
      gridIndex: 0,
      fetch: async (start, limit) => {
        const page = await photoPage(parentId, start, limit);
        if (start === seen.length) seen.push(...page.map((i) => i.Id));
        return page;
      },
      isStart: (i) => i.Id.toLowerCase() === startId.toLowerCase(),
    });
  } catch {
    failed = true;
    index = 0;
  }
  if (!seen.length) {
    if (failed) throw new Error("photos failed");
    return { ids: [], index: 0 };
  }
  void (async () => {
    try {
      let start = seen.length;
      let last = seen.length % FOLDER_PAGE === 0 ? FOLDER_PAGE : 0;
      while (last === FOLDER_PAGE && start < FOLDER_MAX) {
        await whenVisible();
        if (!isAlive()) return;
        const page = await photoPage(parentId, start, FOLDER_PAGE);
        if (!isAlive()) return;
        seen.push(...page.map((i) => i.Id));
        start += page.length;
        last = page.length;
        onMore([...seen]);
      }
    } catch {
      /* what was loaded is enough */
    }
  })();
  return { ids: [...seen], index: Math.min(index, seen.length - 1) };
}
