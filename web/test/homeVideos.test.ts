import { test } from "node:test";
import assert from "node:assert/strict";
import { homeVideoLibraryIds, idSet, isHomeVideos, withoutHomeVideos } from "../src/lib/homeVideos.ts";

test("home-videos libraries are found by CollectionType, not name or id", () => {
  const views = [
    { Id: "a1", CollectionType: "movies" },
    { Id: "b2", CollectionType: "homevideos" },
    { Id: "c3", CollectionType: "HomeVideos" },
    { Id: "d4", CollectionType: undefined },
    { CollectionType: "homevideos" },
  ];
  assert.deepEqual(homeVideoLibraryIds(views), ["b2", "c3"]);
  assert.deepEqual(homeVideoLibraryIds(null), []);
  assert.equal(isHomeVideos(7), false);
});

test("resume drops home-video ids (case-insensitive) and keeps the order", () => {
  const items = [{ Id: "AA" }, { Id: "bb" }, { Id: "cc" }];
  assert.deepEqual(withoutHomeVideos(items, idSet(["aa", "CC"]), 20).map((i) => i.Id), ["bb"]);
});

test("no home ids: everything stays, still capped", () => {
  const items = Array.from({ length: 5 }, (_, i) => ({ Id: `i${i}` }));
  assert.equal(withoutHomeVideos(items, new Set(), 3).length, 3);
});

test("the cap fills from the over-asked list after the drop", () => {
  const items = Array.from({ length: 6 }, (_, i) => ({ Id: `i${i}` }));
  assert.deepEqual(withoutHomeVideos(items, idSet(["i0", "i1"]), 3).map((i) => i.Id), ["i2", "i3", "i4"]);
});
