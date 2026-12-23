import { test } from "node:test";
import assert from "node:assert/strict";
import { filterHub, inTab, parseHub } from "../src/lib/collections.ts";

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

test("the hub opened from Shows starts on TV Shows; a choice counts there afterwards and leaves the Movies one alone", async () => {
  const { loadTab, saveTab } = await import("../src/lib/collections.ts");
  const kept = new Map<string, string>();
  (globalThis as { localStorage?: unknown }).localStorage = { getItem: (k: string) => kept.get(k) ?? null, setItem: (k: string, v: string) => void kept.set(k, v) };
  try {
    assert.deepEqual([loadTab(false), loadTab(true)], ["movie", "tv"]);
    saveTab("all");
    assert.deepEqual([loadTab(false), loadTab(true)], ["all", "tv"]);
    saveTab("movie", true);
    assert.deepEqual([loadTab(false), loadTab(true)], ["all", "movie"]);
  } finally {
    delete (globalThis as { localStorage?: unknown }).localStorage;
  }
  const { readFileSync } = await import("node:fs");
  assert.match(readFileSync(new URL("../src/screens/Collections.tsx", import.meta.url), "utf8"), /useCollTab\(navActive\(place\) === "shows"\)/);
});
