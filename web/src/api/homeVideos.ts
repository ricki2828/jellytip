// Home Movies calls (Jellyfin, the person's own token): their views (to find a home-videos library), a folder's children, and the
// photo list a slideshow pages through. New file on purpose: api/jellyfin.ts is another lane's. Home videos stay out of Continue
// Watching and add no searchable types (api/jellyfin.ts / the sport lane did the Continue part).
import { useEffect, useState } from "react";
import { getItems, jf, uid, type Item } from "./jellyfin";
import { afterStartup } from "../lib/startup";
import { BROWSE_SORT, SLIDESHOW_MAX, SLIDESHOW_PAGE, navEntries, slideshowIndex, type ViewLike } from "../lib/homeMovies";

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

/** Nav: one entry per home-videos library, [] until known or when there is none. A failed ask shows nothing now and tries again next mount. */
export function useHomeMovieEntries(): { id: string; label: string }[] {
  const [entries, setEntries] = useState<{ id: string; label: string }[]>([]);
  useEffect(() => {
    let alive = true;
    const run = () => void afterStartup().then(loadViews).then((v) => alive && setEntries(navEntries(v)), () => undefined);
    run();
    window.addEventListener("jellytip-session", run);
    return () => {
      alive = false;
      window.removeEventListener("jellytip-session", run);
    };
  }, []);
  return entries;
}

// ---------- browse ----------

const PAGE_FIELDS = { Fields: "PrimaryImageAspectRatio", EnableUserData: true } as const;

const FOLDER_TTL_MS = 10 * 60_000;
const folders = new Map<string, { uid: string; at: number; items: Item[] }>();
if (typeof window !== "undefined") window.addEventListener("jellytip-session", () => folders.clear());

/** What a folder showed last time (this person, under 10 min): Back paints it with no request, so scroll restores onto real content. */
export function peekFolder(parentId: string): Item[] | null {
  const m = folders.get(parentId);
  return m && m.uid === uid() && Date.now() - m.at < FOLDER_TTL_MS ? m.items : null;
}

/** A folder's children in TV's order (SortName ascending): folders, videos and photos, paged until the end. Only a read is remembered. */
export async function folderItems(parentId: string): Promise<Item[]> {
  const u = uid();
  const items = await readFolder(parentId);
  if (uid() === u) folders.set(parentId, { uid: u, at: Date.now(), items });
  return items;
}

async function readFolder(parentId: string): Promise<Item[]> {
  const out: Item[] = [];
  while (out.length < SLIDESHOW_MAX) {
    const r = await getItems({ ParentId: parentId, ...BROWSE_SORT, ...PAGE_FIELDS, StartIndex: out.length, Limit: SLIDESHOW_PAGE });
    out.push(...r.Items);
    if (r.Items.length < SLIDESHOW_PAGE) break;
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
 * a failed lookup starts at the first photo). `rest` keeps loading the remaining pages in the background and calls back with the
 * full list.
 */
export async function openSlideshow(parentId: string, startId: string, onMore: (all: string[]) => void): Promise<{ ids: string[]; index: number }> {
  const seen: string[] = [];
  let index = 0;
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
    index = 0;
  }
  if (!seen.length) throw new Error("no photos");
  // the rest, quietly
  void (async () => {
    try {
      let start = seen.length;
      let last = seen.length % SLIDESHOW_PAGE === 0 && seen.length > 0 ? SLIDESHOW_PAGE : 0;
      while (last === SLIDESHOW_PAGE && start < SLIDESHOW_MAX) {
        const page = await photoPage(parentId, start, SLIDESHOW_PAGE);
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
