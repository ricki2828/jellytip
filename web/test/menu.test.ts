// The menu (Ricki 23-Dec, menu A): Tonight · Movies · Shows · Live · Search. Every route's menu item, every old link's page, the
// tabs inside Movies and Shows, a second tap, and what kids and limited profiles see.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { collectionPath, menuItems, menuTap, navActive, pageTabFor, pageTabs, type NavItem } from "../src/lib/navModel.ts";
import { partAt } from "../src/lib/dayPart.ts";
import { parseHash } from "../src/lib/routeParse.ts";
import { parseHash as parseHashBefore } from "./fixtures/routeParse-187633c0.ts"; // that commit's file, byte for byte
import { parseRows } from "../src/lib/rows.ts";
import { JT_ICONS } from "../src/kit/icons.gen.ts";

const read = (rel: string) => readFileSync(new URL(`../src/${rel}`, import.meta.url), "utf8");
const app = read("App.tsx");
const nav = read("components/Nav.tsx");
const ID = "0123456789abcdef0123456789abcdef";

/** Every link the app has had: what is in the code, the server's notifications, and addresses people may have saved. */
const LINKS: [hash: string, page: string, item: NavItem | null][] = [
  ["", "home", "home"],
  ["#/home", "home", "home"],
  ["#/tonight", "tonight", "home"],
  ["#/no-such-page", "home", "home"],
  ["#/movies", "movies", "movies"],
  ["#/movies/all", "moviesall", "movies"],
  ["#/movies/all?sort=runtime&dir=asc", "moviesall", "movies"],
  ["#/movies/mylist", "mylistmovies", "movies"],
  ["#/shows", "shows", "shows"],
  ["#/shows/all?g=Drama", "showsall", "shows"],
  ["#/shows/mylist", "mylistshows", "shows"],
  ["#/collections", "collections", "movies"],
  ["#/collections/franchise%3A645", "collectionrow", "movies"],
  ["#/collections?from=shows", "collections", "shows"],
  ["#/collections/tv%3A7?from=shows", "collectionrow", "shows"],
  ["#/collections?from=somewhere", "collections", "movies"],
  ["#/journeys", "journeys", "movies"],
  ["#/journeys/cur%3Aa-slow-start", "journey", "movies"],
  ["#/journeys/not-an-id", "journeys", "movies"],
  ["#/live", "live", "live"],
  ["#/livetv", "livetv", "live"],
  ["#/channels", "channels", "live"],
  ["#/upcoming", "upcoming", "live"],
  ["#/games", "games", "live"],
  ["#/games?fid=f9", "games", "live"],
  ["#/reminders", "reminders", "live"],
  ["#/fantasy", "fantasy", "live"],
  ["#/recordings", "recordings", "live"],
  ["#/search", "search", "search"],
  ["#/search?q=storm", "search", "search"],
  ["#/ask", "search", "search"],
  ["#/ask/chat?q=storm", "search", "search"],
  ["#/inbox", "inbox", "inbox"],
  [`#/homevideos/${ID}`, "homevideos", "homevideos"],
  [`#/homevideos/${ID}/${ID}?photo=${ID}`, "homevideos", "homevideos"],
  ["#/settings", "settings", "you"],
  ["#/taste", "taste", "you"],
  ["#/iptv", "iptv", "you"],
  ["#/downloads", "downloads", "you"],
  ["#/discover", "discover", "you"],
  [`#/manage?item=${ID}`, "manage", "you"],
  // Pages of their own: nothing in the menu is current, as before
  ["#/freespace", "freespace", null],
  ["#/recap?month=2026-11", "recap", null],
  ["#/movienight?join=abc", "movienight", null],
  [`#/item/${ID}`, "item", null],
  [`#/item/${ID}?season=${ID}`, "item", null],
  [`#/person/${ID}?name=Ana`, "person", null],
  ["#/collection/645", "collection", null],
  ["#/list/wet-films", "list", null],
  ["#/iptv/item?id=p1:m:5", "iptvitem", null],
  [`#/play/${ID}?start=0`, "play", null],
  ["#/iptv/play?channel=p1:11", "iptvplay", null],
];

test("every route in the app has its menu item", () => {
  for (const [hash, page, item] of LINKS) {
    const r = parseHash(hash);
    assert.equal(r.name, page, hash);
    assert.equal(navActive(r), item, hash);
  }
  // A new page must be added above, and a page that is gone must leave it
  const drawn = new Set([...app.matchAll(/route\.name === "([a-z]+)"/g)].map((m) => m[1]));
  const names = [...read("lib/routeParse.ts").matchAll(/name: (?:[^,{}]*[?:] )?"([a-z]+)"/g)].map((m) => m[1]);
  assert.ok(drawn.size > 30 && names.length > 10);
  const walked = new Set(LINKS.map(([, page]) => page));
  assert.deepEqual([...new Set([...drawn, ...names])].filter((n) => !walked.has(n)), []);
  assert.deepEqual([...walked].filter((n) => !drawn.has(n)), []);
});

test("every old link opens the page it opened on 187633c0", () => {
  for (const [hash] of LINKS) {
    const [now, then] = [parseHash(hash), parseHashBefore(hash)];
    assert.deepEqual([now.name, now.params, now.query.toString()], [then.name, then.params, then.query.toString()], hash);
  }
  // and the page behind each name is the same screen
  const screens = Object.fromEntries([...app.matchAll(/\{route\.name === "([a-z]+)" && [^\n]*?<([A-Z][A-Za-z]+)/g)].map((m) => [m[1], m[2]]));
  assert.deepEqual(screens, {
    live: "LiveHome", home: "Home", fantasy: "FantasyPage", movies: "Library", shows: "Library", moviesall: "Browse", showsall: "Browse",
    mylistmovies: "CollectionRow", mylistshows: "CollectionRow", search: "Search", tonight: "Tonight", channels: "Channels", movienight: "MovieNight",
    downloads: "Downloads", collections: "Collections", collectionrow: "CollectionRow", person: "Person", discover: "Discover", manage: "Manage",
    freespace: "FreeSpace", recap: "Recap", collection: "Collection", item: "Details", settings: "Settings", taste: "Taste", inbox: "Inbox",
    homevideos: "HomeMovies", journeys: "Journeys", journey: "Journey", list: "ListPage", iptv: "IptvSettings", livetv: "LiveTv",
    recordings: "RecordingsPage", upcoming: "SportRoute", games: "SportRoute", reminders: "RemindersPage", iptvitem: "IptvDetails",
  });
});

test("the pages that have no Back arrow are the same as on 187633c0", () => {
  const roots = read("lib/router.ts").match(/const ROOTS = new Set\(\[([^\]]*)\]/)?.[1].match(/[a-z]+/g);
  assert.deepEqual(roots, ["home", "movies", "shows", "search", "downloads", "fantasy", "discover", "livetv", "recordings", "upcoming", "collections", "inbox", "channels", "live", "games", "reminders"]);
});

test("five items in order; the first is Today until 5 pm and Tonight after", () => {
  const at = (h: number, m = 0) => menuItems(partAt(new Date(2026, 11, 23, h, m).getTime())).map((i) => i.label);
  assert.deepEqual(at(9), ["Today", "Movies", "Shows", "Live", "Search"]);
  assert.deepEqual(at(16, 59), ["Today", "Movies", "Shows", "Live", "Search"]);
  assert.deepEqual(at(17), ["Tonight", "Movies", "Shows", "Live", "Search"]);
  assert.match(nav, /menuItems\(dayPart\)/);
  assert.match(nav, /const dayPart = useDayPart\(\)/);
});

test("each item opens a page that lights it, and has its own picture from the Dip set", () => {
  const items = menuItems("Tonight");
  for (const i of items) {
    assert.equal(navActive(parseHash(`#/${i.href}`)), i.key);
    assert.ok(i.icon in JT_ICONS, i.icon);
  }
  assert.equal(new Set(items.map((i) => i.icon)).size, 5);
});

test("a second tap: the item's first page goes to the top, its other pages open the first page", () => {
  const items = menuItems("Tonight");
  for (const [hash] of LINKS) {
    const r = parseHash(hash);
    for (const i of items) assert.equal(menuTap(r.name, i.href), r.name === i.href ? "top" : "open", `${hash} ${i.href}`);
  }
  assert.equal(menuTap("mylistmovies", "movies"), "open");
  assert.equal(menuTap("collections", "shows"), "open");
  // both menus use it, and an item always opens its first page: a last place comes back with Back only, as before
  assert.equal(nav.match(/href=\{`#\/\$\{r\.href\}`\}/g)?.length, 2);
  assert.equal(nav.match(/again\(r\.href\)/g)?.length, 2);
});

const both = { collections: true, journeys: true };
const tabs = (hash: string, f = both) => pageTabs(parseHash(hash), f);

test("tabs: Movies has Movies, Collections, Favorites, Journeys; Shows has Shows, Collections, Favorites", () => {
  for (const h of ["#/movies", "#/movies/all", "#/movies/mylist", "#/collections", "#/collections/x", "#/journeys"]) assert.deepEqual(tabs(h).map((t) => t.label), ["Movies", "Collections", "Favorites", "Journeys"], h);
  for (const h of ["#/shows", "#/shows/all", "#/shows/mylist", "#/collections?from=shows", "#/collections/x?from=shows"]) assert.deepEqual(tabs(h).map((t) => t.label), ["Shows", "Collections", "Favorites"], h);
  for (const h of ["#/home", "#/live", "#/search", "#/journeys/cur%3Aa", `#/item/${ID}`]) assert.deepEqual(tabs(h), [], h);
});

test("a tab opens a page that keeps the same menu item and the same tab", () => {
  for (const page of ["#/movies", "#/shows"])
    for (const t of tabs(page)) {
      const r = parseHash(t.href);
      assert.equal(navActive(r), page.slice(2), t.href);
      assert.equal(pageTabFor(r.name), t.key, t.href);
    }
});

test("a collection opened from Shows keeps Shows lit; from anywhere else it is Movies", () => {
  const lit = (id: string | null, on: string) => navActive(parseHash(`#${collectionPath(id, parseHash(on))}`));
  for (const on of ["#/shows", "#/collections?from=shows", "#/collections/a%3A1?from=shows"]) assert.equal(lit("tv:7", on), "shows", on);
  for (const on of ["#/movies", "#/collections", "#/home", "#/search?q=x"]) assert.equal(lit("tv:7", on), "movies", on);
  assert.equal(collectionPath("tv:7", parseHash("#/collections")), "/collections/tv%3A7"); // the old address, unchanged
  assert.equal(parseHash(`#${collectionPath("tv:7", parseHash("#/shows"))}`).params.id, "tv:7");
});

test("kids and limited profiles: no tab for what the server has nothing of, and nothing they could not open before", () => {
  const none = { collections: false, journeys: false };
  assert.deepEqual(tabs("#/movies", none).map((t) => t.key), ["movies", "favorites"]);
  assert.deepEqual(tabs("#/shows", none).map((t) => t.key), ["shows", "favorites"]);
  assert.deepEqual(tabs("#/movies", { ...none, journeys: true }).map((t) => t.key), ["movies", "favorites", "journeys"]);
  // On such a page by an old link, its tab shows
  assert.deepEqual(tabs("#/journeys", none).map((t) => t.key), ["movies", "favorites", "journeys"]);
  assert.deepEqual(tabs("#/collections?from=shows", none).map((t) => t.key), ["shows", "collections", "favorites"]);
  // Before: the menu had home, movies, live, journeys, search; its tabs movies, shows, collections, mylist; Library's button shows/mylist
  const before = new Set(["home", "movies", "shows", "live", "journeys", "search", "collections", "mylistmovies", "mylistshows"]);
  const now = [...menuItems("Today").map((i) => `#/${i.href}`), ...tabs("#/movies").map((t) => t.href), ...tabs("#/shows").map((t) => t.href)];
  for (const h of now) assert.ok(before.has(parseHash(h).name), h);
  // admin pages stay behind the admin check
  assert.match(app, /route\.name === "discover" \|\| route\.name === "manage" \|\| route\.name === "freespace"\) && !session\.isAdmin/);
});

test("one place decides what lights up", () => {
  for (const f of ["App.tsx", "components/Nav.tsx", "components/WatchTabs.tsx"]) assert.ok(!/["']mylist|from=shows|get\("from"\)/.test(read(f).replace(/route\.name === "mylist(movies|shows)" && /g, "")), f);
});

test("the menu says Search, with one search entry; Cmd or Ctrl+K goes to the box", () => {
  assert.ok(!/\bAsk\b|nav-search/.test(nav));
  assert.equal(nav.match(/"#\/search"/g), null);
  assert.match(nav, /e\.metaKey \|\| e\.ctrlKey\) && e\.key\.toLowerCase\(\) === "k"/);
  assert.match(nav, /querySelector<HTMLInputElement>\("\.sr-box input"\)/);
  assert.match(read("screens/Search.tsx"), /className="sr-box"/);
});

test("Favorites is the one word: no screen says My list, and the server's row title is changed on arrival", () => {
  const files = readdirSync(new URL("../src/", import.meta.url), { recursive: true, encoding: "utf8" }).filter((f) => /\.tsx?$/.test(f));
  assert.ok(files.length > 200);
  for (const f of files) {
    const code = read(f).replace(/\/\*[\s\S]*?\*\//g, "").replace(/(^|\s)\/\/.*$/gm, "");
    assert.ok(!/(?<!\^)\bmy list\b/i.test(code), f);
  }
  const row = (family: string, title: string) => parseRows([{ id: "a", family, title, itemIds: ["x"] }])?.[0].title;
  assert.equal(row("mylist", "My list · Films"), "Favorites · Movies");
  assert.equal(row("mylist", "My list · Shows"), "Favorites · Shows");
  assert.equal(row("list", "My list of storms"), "My list of storms"); // somebody's own list keeps its name
});
