// Home Movies rules (TV JellytipHomeMovies.kt, JellytipHomeMoviesTest): library pick by type, labels, open action, slideshow paging.
import { test } from "node:test";
import assert from "node:assert/strict";
import { browseTypes, BROWSE_SORT, clampIndex, entryLabel, homeVideoLibraries, homeVideosPath, isHomeVideos, navEntries, openFor, slideshowIndex, stepIndex, swipeDir } from "../src/lib/homeMovies.ts";
import { parseHash } from "../src/lib/routeParse.ts";
import { navActive } from "../src/lib/navModel.ts";

const A = "a".repeat(32);
const B = "B".repeat(32);
const views = [
  { Id: "d".repeat(32), Name: "Movies", CollectionType: "movies" },
  { Id: A.toUpperCase(), Name: "Home Videos and Photos", CollectionType: "homevideos" },
];

test("a home-videos library is picked by type, never by name or id", () => {
  assert.equal(isHomeVideos("homevideos"), true);
  assert.equal(isHomeVideos("HomeVideos"), true);
  assert.equal(isHomeVideos("movies"), false);
  assert.equal(isHomeVideos(undefined), false);
  assert.equal(homeVideoLibraries([{ Id: "x", Name: "Home Videos", CollectionType: "movies" }]).length, 0);
});

test("nav entries: none without such a library; one reads Home Movies; two keep their server names; ids are lower case", () => {
  assert.deepEqual(navEntries([views[0]]), []);
  assert.deepEqual(navEntries(views), [{ id: A, label: "Home Movies" }]);
  const two = [...views, { Id: B, Name: "Photos 2020", CollectionType: "homevideos" }];
  assert.deepEqual(navEntries(two).map((e) => e.label), ["Home Videos and Photos", "Photos 2020"]);
  assert.equal(entryLabel(views[1], 1), "Home Movies");
});

test("open: videos play, photos slideshow, folders descend, anything else nothing", () => {
  assert.equal(openFor("Video"), "play");
  assert.equal(openFor("Photo"), "slideshow");
  assert.equal(openFor("Folder"), "folder");
  assert.equal(openFor("PhotoAlbum"), "folder");
  assert.equal(openFor("Movie"), "none");
});

test("browse: every child (no type filter) sorted by name ascending; the recursive form is media only", () => {
  assert.equal(browseTypes(false), undefined);
  assert.equal(browseTypes(true), "Video,Photo");
  assert.deepEqual(BROWSE_SORT, { SortBy: "SortName", SortOrder: "Ascending" });
});

test("route: #/homevideos/<lib>[/<folder>][?photo=]; bad ids go Home; a bad photo is dropped", () => {
  const r = parseHash(`#/homevideos/${A.toUpperCase()}/${B}?photo=${A}`);
  assert.equal(r.name, "homevideos");
  assert.deepEqual(r.params, { lib: A, folder: B.toLowerCase() });
  assert.equal(r.query.get("photo"), A);
  assert.equal(parseHash(`#/homevideos/${A}`).params.folder, undefined);
  assert.equal(parseHash("#/homevideos").name, "home");
  assert.equal(parseHash("#/homevideos/nope").name, "home");
  assert.equal(parseHash(`#/homevideos/${A}/..%2Fx`).name, "home");
  assert.equal(parseHash(`#/homevideos/${A}?photo=../x`).query.get("photo"), null);
  assert.equal(homeVideosPath(A, B, A), `/homevideos/${A}/${B}?photo=${A}`);
  assert.equal(homeVideosPath(A), `/homevideos/${A}`);
  assert.equal(navActive({ name: "homevideos" }), "homevideos");
});

const list = (n: number) => Array.from({ length: n }, (_, i) => `p${i}`);
const pager = (all: string[]) => {
  const calls: number[] = [];
  return { calls, fetch: async (start: number, limit: number) => (calls.push(start), all.slice(start, start + limit)) };
};

test("slideshow index: found on the first page, on a later page (stops there), or not found (grid index clamped)", async () => {
  const all = list(1200);
  let p = pager(all);
  assert.equal(await slideshowIndex({ gridIndex: 9, fetch: p.fetch, isStart: (x) => x === "p3" }), 3);
  assert.deepEqual(p.calls, [0]);
  p = pager(all);
  assert.equal(await slideshowIndex({ gridIndex: 0, fetch: p.fetch, isStart: (x) => x === "p700" }), 700);
  assert.deepEqual(p.calls, [0, 500]); // stopped at the page that has it
  p = pager(all);
  assert.equal(await slideshowIndex({ gridIndex: 5000, fetch: p.fetch, isStart: () => false }), 1199); // clamped into what was seen
  assert.equal(await slideshowIndex({ gridIndex: 3, fetch: async () => [], isStart: () => true }), 0); // nothing seen
});

test("slideshow index: stops at maxItems; a failed page rejects (the caller starts at the first photo)", async () => {
  const p = pager(list(100000));
  assert.equal(await slideshowIndex({ gridIndex: 0, fetch: p.fetch, isStart: () => false, pageSize: 500, maxItems: 1500 }), 0);
  assert.deepEqual(p.calls, [0, 500, 1000]);
  await assert.rejects(slideshowIndex({ gridIndex: 0, fetch: async () => Promise.reject(new Error("503")), isStart: () => true }));
});

test("step wraps; swipe needs a mostly sideways drag of 48 px", () => {
  assert.equal(stepIndex(0, 3, -1), 2);
  assert.equal(stepIndex(2, 3, 1), 0);
  assert.equal(stepIndex(0, 0, 1), 0);
  assert.equal(clampIndex(-4, 5), 0);
  assert.equal(clampIndex(9, 5), 4);
  assert.equal(swipeDir(-80, 10), 1);
  assert.equal(swipeDir(80, -10), -1);
  assert.equal(swipeDir(30, 0), 0);
  assert.equal(swipeDir(-80, 70), 0); // mostly vertical = a scroll
});
