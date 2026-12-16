import { test } from "node:test";
import assert from "node:assert/strict";
import { LIVE_ROUTES, WATCH_ROUTES, liveDefault, liveTabFor, liveTabHref, liveTabs, navActive, roomFor, watchTabFor, watchTabHref } from "../src/lib/navModel.ts";

const none = { liveTv: false, fantasyLinked: false, hasRecs: false, hasUpcoming: false };

test("Live sub-tabs: channels + sport always, the rest by condition, in order", () => {
  assert.deepEqual(liveTabs(none), ["channels", "sport"]);
  assert.deepEqual(liveTabs({ liveTv: true, fantasyLinked: true, hasRecs: true, hasUpcoming: true }), ["guide", "channels", "sport", "fantasy", "recordings"]);
  assert.deepEqual(liveTabs({ ...none, hasRecs: true }), ["channels", "sport", "recordings"]);
});

test("#/live default: Guide when opted in, else My Channels", () => {
  assert.equal(liveDefault(true), "livetv");
  assert.equal(liveDefault(false), "channels");
});

test("every old live route lights Live and maps to a tab", () => {
  for (const r of LIVE_ROUTES) assert.equal(navActive(r), "live", r);
  for (const r of LIVE_ROUTES.filter((x) => x !== "live")) assert.ok(liveTabFor(r), r);
  assert.equal(liveTabFor("games"), "sport");
});

test("tab hrefs point at routes that map back to the same tab", () => {
  for (const k of ["guide", "channels", "sport", "fantasy", "recordings"] as const) {
    assert.equal(liveTabFor(liveTabHref(k).slice(2)), k);
  }
});

test("other routes", () => {
  assert.equal(navActive("moviesall"), "movies");
  assert.equal(navActive("showsall"), "shows");
  assert.equal(navActive("journey"), "journeys");
  assert.equal(navActive("journeys"), "journeys"); // its own item, not Collections
  assert.equal(navActive("collectionrow"), "collections");
  assert.equal(navActive("manage"), "you");
  assert.equal(navActive("iptv"), "you");
  assert.equal(navActive("item"), null);
  assert.equal(navActive("home"), "home");
});

test("every Live sub-route is a root (no Back arrow)", async () => {
  const { readFileSync } = await import("node:fs");
  const src = readFileSync(new URL("../src/lib/router.ts", import.meta.url), "utf8");
  const roots = src.match(/const ROOTS = new Set\(\[([^\]]*)\]/)?.[1] ?? "";
  for (const r of LIVE_ROUTES) assert.ok(roots.includes(`"${r}"`), r);
  assert.equal(liveTabFor("games"), "sport");
});

test("System 2030 5-Room Spatial IA maps every route to its primary room and Watch sub-tab", () => {
  assert.equal(roomFor("home"), "tonight");
  assert.equal(roomFor("tonight"), "tonight");
  for (const r of WATCH_ROUTES) {
    assert.equal(roomFor(r), "watch", r);
    assert.ok(watchTabFor(r), r);
  }
  assert.equal(roomFor("livetv"), "live");
  assert.equal(roomFor("games"), "live");
  assert.equal(roomFor("journeys"), "journeys");
  assert.equal(roomFor("journey"), "journeys");
  assert.equal(roomFor("search"), "ask");
  assert.equal(roomFor("item"), null);
  assert.equal(watchTabHref("collections"), "#/collections");
  assert.equal(watchTabHref("mylist"), "#/movies/mylist");
});
