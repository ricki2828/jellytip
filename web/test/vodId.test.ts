// IPTV id kinds: only a film or series id has a /v1/iptv/vod page; an episode id never does (it 404s by design).
import { test } from "node:test";
import assert from "node:assert/strict";
import { canLookUpVod, heroDetailsPath, heroTrailerId, vodIdKind } from "../src/lib/vodId.ts";

test("id kinds: film, series, episode, malformed", () => {
  assert.equal(vodIdKind("pp1:m:123"), "film");
  assert.equal(vodIdKind("pp1:s:77"), "series");
  assert.equal(vodIdKind("pp1:e:5"), "episode");
  assert.equal(vodIdKind("pp1:e:5.1_a-b"), "episode");
  for (const bad of ["", "pp1", "pp1:x:1", "pp1:m:", ":m:1", "pp1:m:a b", "pp1:m:1/2", "a:b:c:d", "pp1:M:1", undefined as unknown as string, null as unknown as string, 5 as unknown as string]) assert.equal(vodIdKind(bad), null, String(bad));
});

test("only film and series ids may be looked up", () => {
  assert.equal(canLookUpVod("pp1:m:1"), true);
  assert.equal(canLookUpVod("pp1:s:1"), true);
  assert.equal(canLookUpVod("pp1:e:1"), false);
  assert.equal(canLookUpVod("junk"), false);
});

test("hero Details / click: a film or series opens its own page", () => {
  assert.equal(heroDetailsPath({ id: "pp1:m:1" }), "/iptv/item?id=pp1%3Am%3A1");
  assert.equal(heroDetailsPath({ id: "pp1:s:2" }), "/iptv/item?id=pp1%3As%3A2");
});

test("hero Details / click on an episode tile: the series page when the tile carries a valid series id, else NOTHING (never the player, never /iptv/item?id=<episode>)", () => {
  assert.equal(heroDetailsPath({ id: "pp1:e:3", seriesId: "pp1:s:2" }), "/iptv/item?id=pp1%3As%3A2");
  for (const t of [{ id: "pp1:e:3", seriesId: null }, { id: "pp1:e:3" }, { id: "pp1:e:3", seriesId: "pp1:e:9" }, { id: "pp1:e:3", seriesId: "junk" }, { id: "junk" }]) {
    const p = heroDetailsPath(t);
    assert.equal(p, null);
  }
  // and whatever it answers is never a player route
  for (const t of [{ id: "pp1:m:1" }, { id: "pp1:s:2" }, { id: "pp1:e:3", seriesId: "pp1:s:2" }, { id: "pp1:e:3" }]) assert.ok(!(heroDetailsPath(t) ?? "").startsWith("/iptv/play"));
});

test("hero trailer: an episode tile previews its series' trailer (or nothing); films and series their own", () => {
  assert.equal(heroTrailerId({ id: "pp1:m:1" }), "pp1:m:1");
  assert.equal(heroTrailerId({ id: "pp1:e:3", seriesId: "pp1:s:2" }), "pp1:s:2");
  assert.equal(heroTrailerId({ id: "pp1:e:3" }), null);
  assert.equal(heroTrailerId({ id: "junk" }), null);
});
