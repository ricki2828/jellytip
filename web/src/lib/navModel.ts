// Navigation model (pure, no imports: tested in test/navModel.test.ts). Which top-level item a route lights up, and which Live sub-tabs show.

export type LiveTabKey = "guide" | "channels" | "sport" | "fantasy" | "recordings";

/** Routes that belong to the Live room. Old links (#/livetv, #/channels, ...) keep working and light Live. */
export const LIVE_ROUTES: readonly string[] = ["live", "livetv", "channels", "upcoming", "games", "reminders", "fantasy", "recordings"];

/** Routes reached from the avatar menu (the avatar shows as current). */
const YOU_ROUTES = new Set(["settings", "taste", "iptv", "downloads", "discover", "manage"]);

export type NavItem = "home" | "movies" | "shows" | "live" | "collections" | "journeys" | "homevideos" | "search" | "inbox" | "you";

/** Route name → the nav item that is current (null: nothing, e.g. a detail page). */
export function navActive(route: string): NavItem | null {
  if (LIVE_ROUTES.includes(route)) return "live";
  if (route === "moviesall" || route === "mylistmovies") return "movies";
  if (route === "showsall" || route === "mylistshows") return "shows";
  if (route === "collectionrow") return "collections";
  if (route === "journey") return "journeys";
  if (YOU_ROUTES.has(route)) return "you";
  switch (route) {
    case "home":
    case "movies":
    case "shows":
    case "collections":
    case "journeys":
    case "homevideos":
    case "search":
    case "inbox":
      return route;
    default:
      return null;
  }
}

export interface LiveFlags {
  liveTv: boolean;
  fantasyLinked: boolean;
  hasRecs: boolean;
  /** Upcoming sport exists (Game Centre is always reachable from the Sport tab). */
  hasUpcoming: boolean;
}

/** Sub-tabs of the Live room, in order. My Channels and Sport always show: the room is never empty and does not shift. */
export function liveTabs(f: LiveFlags): LiveTabKey[] {
  const tabs: LiveTabKey[] = [];
  if (f.liveTv) tabs.push("guide");
  tabs.push("channels", "sport");
  if (f.fantasyLinked) tabs.push("fantasy");
  if (f.hasRecs) tabs.push("recordings");
  return tabs;
}

/** Where #/live lands. */
export const liveDefault = (liveTv: boolean): string => (liveTv ? "livetv" : "channels");

/** Route name → the Live sub-tab it belongs to. */
export function liveTabFor(route: string): LiveTabKey | null {
  switch (route) {
    case "livetv":
      return "guide";
    case "channels":
      return "channels";
    case "upcoming":
    case "games":
    case "reminders":
      return "sport";
    case "fantasy":
      return "fantasy";
    case "recordings":
      return "recordings";
    default:
      return null;
  }
}

/** Hash target for a sub-tab. */
export const liveTabHref = (k: LiveTabKey): string => `#/${k === "guide" ? "livetv" : k === "sport" ? "upcoming" : k}`;

export const LIVE_TAB_LABEL: Record<LiveTabKey, string> = { guide: "Guide", channels: "My Channels", sport: "Sport", fantasy: "Fantasy", recordings: "Recordings" };

// ---------- System 2030: 5-Room Spatial IA (Tonight · Watch · Live · Journeys · Ask) ----------

export type RoomKey = "tonight" | "watch" | "live" | "journeys" | "ask";

export type WatchTabKey = "movies" | "shows" | "collections" | "mylist";

/** Routes that belong to the Watch room (Movies · Shows · Collections · My List). */
export const WATCH_ROUTES: readonly string[] = ["movies", "shows", "moviesall", "showsall", "mylistmovies", "mylistshows", "collections", "collectionrow"];

export function watchTabFor(route: string): WatchTabKey | null {
  switch (route) {
    case "movies":
    case "moviesall":
      return "movies";
    case "shows":
    case "showsall":
      return "shows";
    case "collections":
    case "collectionrow":
      return "collections";
    case "mylistmovies":
    case "mylistshows":
      return "mylist";
    default:
      return null;
  }
}

export const watchTabHref = (k: WatchTabKey): string => (k === "mylist" ? "#/movies/mylist" : `#/${k}`);

export const WATCH_TAB_LABEL: Record<WatchTabKey, string> = {
  movies: "Movies",
  shows: "Shows",
  collections: "Collections",
  mylist: "My List",
};

/** Maps any route to its System 2030 primary room (null for detail/profile/admin screens). */
export function roomFor(route: string): RoomKey | null {
  if (route === "home" || route === "tonight") return "tonight";
  if (WATCH_ROUTES.includes(route)) return "watch";
  if (LIVE_ROUTES.includes(route)) return "live";
  if (route === "journeys" || route === "journey") return "journeys";
  if (route === "search") return "ask";
  return null;
}
