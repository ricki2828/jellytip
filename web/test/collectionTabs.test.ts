import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { filterHub, inTab, loadTab, parseHub, saveTab, startTab } from "../src/lib/collections.ts";

const hub = parseHub({
  sections: [
    { key: "franchises", title: "Franchises", items: [
      { id: "a", title: "A", mediaType: "movie" },
      { id: "b", title: "B", mediaType: "tv" },
      { id: "c", title: "C" },
    ] },
    { key: "shows", title: "Shows", items: [{ id: "d", title: "D", mediaType: "tv" }] },
  ],
});

test("inTab: movie/tv exclusive, unknown on both, all everything", () => {
  assert.equal(inTab({ mediaType: "movie" }, "tv"), false);
  assert.equal(inTab({ mediaType: "tv" }, "tv"), true);
  assert.equal(inTab({ mediaType: null }, "movie"), true);
  assert.equal(inTab({ mediaType: null }, "tv"), true);
  assert.equal(inTab({ mediaType: "tv" }, "all"), true);
});

test("filterHub: filters cards, recounts, drops empty sections", () => {
  const m = filterHub(hub, "movie");
  assert.deepEqual(m.map((s) => [s.key, s.count]), [["franchises", 2]]);
  const t = filterHub(hub, "tv");
  assert.deepEqual(t.map((s) => [s.key, s.items.map((i) => i.id)]), [["franchises", ["b", "c"]], ["shows", ["d"]]]);
  assert.equal(filterHub(hub, "all"), hub);
  assert.deepEqual(filterHub([], "tv"), []);
});

test("the hub opened from Shows starts on TV Shows, or on All when no collection is about TV; from Movies on Movies", () => {
  const films = parseHub({ sections: [{ key: "franchises", title: "Franchises", items: [{ id: "a", title: "A", mediaType: "movie" }] }] });
  assert.equal(startTab(hub, true), "tv");
  assert.equal(startTab(films, true), "all");
  assert.equal(startTab(hub, false), "movie");
  assert.equal(startTab(films, false), "movie");
  for (const h of [hub, films]) assert.ok(filterHub(h, startTab(h, true)).length > 0); // never an empty page
});

test("a filter picked under Shows is kept there and leaves the Movies one alone", () => {
  const kept = new Map<string, string>();
  (globalThis as { localStorage?: unknown }).localStorage = { getItem: (k: string) => kept.get(k) ?? null, setItem: (k: string, v: string) => void kept.set(k, v) };
  try {
    assert.deepEqual([loadTab(false), loadTab(true)], [null, null]);
    saveTab("all");
    assert.deepEqual([loadTab(false), loadTab(true)], ["all", null]);
    saveTab("movie", true);
    assert.deepEqual([loadTab(false), loadTab(true)], ["all", "movie"]);
  } finally {
    delete (globalThis as { localStorage?: unknown }).localStorage;
  }
});

test("the hub decides once, when its list is there, and a pick wins", () => {
  const src = (f: string) => readFileSync(new URL(`../src/${f}`, import.meta.url), "utf8");
  assert.match(src("screens/Collections.tsx"), /useCollTab\(navActive\(place\) === "shows", hub\)/);
  assert.match(src("components/CollTabs.tsx"), /start\.current === null && hub\?\.length\) start\.current = startTab\(hub, fromShows\)/);
  assert.match(src("components/CollTabs.tsx"), /picked \?\? start\.current/);
});
