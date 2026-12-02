// Jellytip "Home Movies" (TV: jellytip/nav/JellytipHomeMovies.kt, 29-Nov). The server's home-videos library (CollectionType
// "homevideos", picked by type, never by id or name) gets a nav entry and a browse page. Pure rules; tested in test/homeVideos.test.ts.

export const HOME_MOVIES_LABEL = "Home Movies";

export const isHomeVideos = (collectionType: string | null | undefined): boolean => (collectionType ?? "").toLowerCase() === "homevideos";

export interface ViewLike {
  Id: string;
  Name: string;
  CollectionType?: string;
}

/** The user's home-videos libraries, server order. */
export const homeVideoLibraries = <T extends ViewLike>(views: readonly T[]): T[] => views.filter((v) => isHomeVideos(v.CollectionType));

/** The nav label: the one home-videos library reads "Home Movies"; with two or more each keeps its server name. */
export const entryLabel = (lib: ViewLike, count: number): string => (count === 1 ? HOME_MOVIES_LABEL : lib.Name);

/** The nav entries (one per library): none when there is no such library. */
export const navEntries = (views: readonly ViewLike[]): { id: string; label: string }[] => {
  const libs = homeVideoLibraries(views);
  return libs.map((l) => ({ id: l.Id.toLowerCase(), label: entryLabel(l, libs.length) }));
};

export const homeVideosPath = (lib: string, folder?: string | null, photo?: string | null): string =>
  `/homevideos/${lib}${folder ? `/${folder}` : ""}${photo ? `?photo=${photo}` : ""}`;

/** What opening an item does: videos play from their resume point, photos open the slideshow, folders descend. */
export type Open = "play" | "slideshow" | "folder" | "none";
export function openFor(type: string): Open {
  switch (type) {
    case "Video":
      return "play";
    case "Photo":
      return "slideshow";
    case "Folder":
    case "PhotoAlbum":
    case "CollectionFolder":
      return "folder";
    default:
      return "none";
  }
}

/**
 * The browse request's types: a non-recursive home-videos page lists every child (no type filter); TV's recursive form lists
 * the media only. Sort = SortName ascending, as the TV's default (SortAndDirection.DEFAULT).
 */
export const BROWSE_SORT = { SortBy: "SortName", SortOrder: "Ascending" } as const;
export const browseTypes = (recursive: boolean): string | undefined => (recursive ? "Video,Photo" : undefined);

/** A folder's list (and the slideshow's photo list) is paged this big, up to this many. */
export const FOLDER_PAGE = 500;
export const FOLDER_MAX = 20_000;
export const SLIDESHOW_PAGE = FOLDER_PAGE;
export const SLIDESHOW_MAX = FOLDER_MAX;

export const clampIndex = (index: number, size: number): number => (size <= 0 ? 0 : Math.min(Math.max(index, 0), size - 1));

/**
 * The slideshow's position of a photo: paged through its (photos-only) list by id, stopping at the page that has it, at the end
 * of the list, or after `maxItems`. Not found: `gridIndex` clamped into what was seen (0 when nothing was). A failed page is
 * the caller's to catch (TV: failure = start at the first photo).
 */
export async function slideshowIndex<T>(opts: {
  gridIndex: number;
  fetch: (start: number, limit: number) => Promise<T[]>;
  isStart: (t: T) => boolean;
  pageSize?: number;
  maxItems?: number;
}): Promise<number> {
  const pageSize = opts.pageSize ?? SLIDESHOW_PAGE;
  const maxItems = opts.maxItems ?? SLIDESHOW_MAX;
  let start = 0;
  while (start < maxItems) {
    const page = await opts.fetch(start, pageSize);
    const at = page.findIndex(opts.isStart);
    if (at >= 0) return start + at;
    start += page.length;
    if (page.length < pageSize) break;
  }
  return clampIndex(opts.gridIndex, start);
}

/** Next / previous photo: wraps at the ends (a slideshow loops). */
export const stepIndex = (i: number, size: number, dir: 1 | -1): number => (size <= 0 ? 0 : (i + dir + size) % size);

/** Horizontal swipe: a drag of at least `min` px, mostly sideways, is a step (left = next); anything else is none. */
export function swipeDir(dx: number, dy: number, min = 48): 1 | -1 | 0 {
  if (Math.abs(dx) < min || Math.abs(dx) < Math.abs(dy) * 1.5) return 0;
  return dx < 0 ? 1 : -1;
}
