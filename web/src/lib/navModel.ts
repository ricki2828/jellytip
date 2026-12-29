import { LIST_WORDS } from "./listWords.ts";
// Navigation model (pure, no imports: tested in test/navModel.test.ts). The menu, which item a route lights up, and the tabs inside Movies, Shows and Live.

export type LiveTabKey = "guide" | "channels" | "sport" | "fantasy" | "recordings";

/** Routes that belong to the Live room. Old links (#/livetv, #/channels, ...) keep working and light Live. */
export const LIVE_ROUTES: readonly string[] = ["live", "livetv", "channels", "upcoming", "games", "reminders", "fantasy", "recordings"];

/** Routes reached from the avatar menu (the avatar shows as current). */
const YOU_ROUTES = new Set(["settings", "taste", "iptv", "downloads", "discover", "manage"]);

// ---------- the menu (Ricki 23-Dec, menu A): Tonight · Movies · Shows · Live · Search ----------

export type MenuKey = "home" | "movies" | "shows" | "live" | "search";

/** `icon` names the item's picture in the Dip set. */
export interface MenuItem {
  key: MenuKey;
  href: string;
  label: string;
  icon: "tonight" | "movies" | "shows" | "live" | "ask";
}

/** The five items in order. The first one's label is the part of the day: Today, and Tonight from 5 pm. */
export const menuItems = (dayPart: string): MenuItem[] => [
  { key: "home", href: "home", label: dayPart, icon: "tonight" },
  { key: "movies", href: "movies", label: "Movies", icon: "movies" },
  { key: "shows", href: "shows", label: "Shows", icon: "shows" },
  { key: "live", href: "live", label: "Live", icon: "live" },
  { key: "search", href: "search", label: "Search", icon: "ask" },
];

export type NavItem = MenuKey | "homevideos" | "inbox" | "you";

/** The part of a parsed route that decides what lights up (lib/routeParse Route fits). */
export interface Place {
  name: string;
  query?: URLSearchParams;
}

/** Collections are in Movies and in Shows; the link says when it was Shows (`?from=shows`). Without it: Movies, as for every old link. */
const openedFromShows = (p: Place): boolean => p.query?.get("from") === "shows";

/** Where the person is → the nav item that is current (null: nothing, e.g. a detail page). The only place that decides it. */
export function navActive(p: Place): NavItem | null {
  if (LIVE_ROUTES.includes(p.name)) return "live";
  if (YOU_ROUTES.has(p.name)) return "you";
  switch (p.name) {
    case "home":
    case "tonight":
      return "home";
    case "movies":
    case "moviesall":
    case "mylistmovies":
    case "journeys":
    case "journey":
      return "movies";
    case "shows":
    case "showsall":
    case "mylistshows":
      return "shows";
    case "collections":
    case "collectionrow":
      return openedFromShows(p) ? "shows" : "movies";
    case "search":
    case "homevideos":
    case "inbox":
      return p.name;
    default:
      return null;
  }
}

/** A film's or a show's own page, from the library or from internet TV. */
export const isTitlePage = (route: string): boolean => route === "item" || route === "iptvitem";

/** A tap on a menu item: on its own first page it goes back to the top, from anywhere else (its other pages too) it opens that page. */
export const menuTap = (current: string, href: string): "top" | "open" => (current === href ? "top" : "open");

/** Path of the Collections hub (id null) or of one collection, keeping Shows lit when it is opened from there. */
export function collectionPath(id: string | null, openedOn: Place): string {
  const path = id == null ? "/collections" : `/collections/${encodeURIComponent(id)}`;
  return navActive(openedOn) === "shows" ? `${path}?from=shows` : path;
}

// ---------- tabs inside Movies and Shows ----------

export type PageTabKey = "movies" | "shows" | "collections" | "favorites" | "journeys";

export interface PageTab {
  key: PageTabKey;
  href: string;
  label: string;
}

/** What the server has for this person. A tab that would open an empty page is left out (kids and limited profiles). */
export interface PageFlags {
  collections: boolean;
  journeys: boolean;
}

/** The tab a route is under; null: a page without the tabs (one journey is a page of its own). */
export function pageTabFor(route: string): PageTabKey | null {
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
      return "favorites";
    case "journeys":
      return "journeys";
    default:
      return null;
  }
}

/** The tabs above a Movies or Shows page, in order. The one the person is on always shows. */
export function pageTabs(p: Place, f: PageFlags): PageTab[] {
  const on = pageTabFor(p.name);
  if (!on) return [];
  const collections = f.collections || on === "collections";
  if (navActive(p) === "shows")
    return [
      { key: "shows", href: "#/shows", label: "Shows" },
      ...(collections ? [{ key: "collections" as const, href: "#/collections?from=shows", label: "Collections" }] : []),
      { key: "favorites", href: "#/shows/mylist", label: LIST_WORDS.name },
    ];
  return [
    { key: "movies", href: "#/movies", label: "Movies" },
    ...(collections ? [{ key: "collections" as const, href: "#/collections", label: "Collections" }] : []),
    { key: "favorites", href: "#/movies/mylist", label: LIST_WORDS.name },
    ...(f.journeys || on === "journeys" ? [{ key: "journeys" as const, href: "#/journeys", label: "Journeys" }] : []),
  ];
}

// ---------- the Live room ----------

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
