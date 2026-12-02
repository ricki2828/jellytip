// In-player "Up next" over a split show (part library, part IPTV), through lib/splitNext (no second algorithm).
import { test } from "node:test";
import assert from "node:assert/strict";
import { pickNext, type LibEpisode, type SplitInput } from "../src/lib/playerNext.ts";
import type { VodEpisode } from "../src/lib/iptvVod.ts";

const lib = (season: number, episode: number, o: Partial<LibEpisode> = {}): LibEpisode => ({ id: `lib${season}x${episode}`, season, episode, name: `Episode ${episode}`, played: false, positionTicks: 0, virtual: false, unaired: false, ...o });
const tv = (episode: number, o: { played?: boolean; title?: string } = {}): VodEpisode => ({ id: `pp1:e:${episode}`, episodeId: String(episode), episode, title: o.title ?? `Episode ${episode}`, played: !!o.played, progress: null });

// Library holds S2 E1-E2 and E6-E7; E3-E5 are placeholders there and live on IPTV (the Celebrity Traitors shape)
const libAll: LibEpisode[] = [lib(2, 1), lib(2, 2), lib(2, 3, { virtual: true }), lib(2, 4, { virtual: true }), lib(2, 5, { virtual: true }), lib(2, 6), lib(2, 7)];
const split = (o: Partial<SplitInput> = {}): SplitInput => ({
  library: libAll,
  iptv: [{ season: 2, episodes: [1, 2, 3, 4, 5].map((n) => tv(n)) }],
  libSeasons: [2],
  iptvSeriesId: "pp1:s:2",
  iptvSeriesTitle: "The Celebrity Traitors",
  ...o,
});
const today = (id: string | null) => (id ? { id, season: null, episode: null, name: id } : null);
const cur = (season: number, episode: number) => ({ season, episode });

test("split show, last of the library part -> the first of the IPTV part", () => {
  const r = pickNext(cur(2, 2), today("lib2x6"), split());
  assert.equal(r?.kind, "iptv");
  assert.deepEqual(r && r.kind === "iptv" ? [r.season, r.episode, r.episodeId, r.seriesId] : null, [2, 3, "pp1:e:3", "pp1:s:2"]);
});

test("split show, last of the IPTV-only part would come back to the library: the library episode", () => {
  // playing library E7... and the reverse: after IPTV E5 the library's E6 (library copy wins on E6)
  const r = pickNext(cur(2, 5), null, split());
  assert.equal(r?.kind, "lib");
  assert.equal(r && r.kind === "lib" ? r.id : null, "lib2x6");
});

test("both sides have the next: the library copy", () => {
  const both = split({ iptv: [{ season: 2, episodes: [1, 2, 3, 4, 5, 6, 7].map((n) => tv(n)) }] });
  const r = pickNext(cur(2, 5), null, both);
  assert.equal(r?.kind, "lib");
  assert.equal(r && r.kind === "lib" ? r.id : null, "lib2x6");
});

test("season boundary across the split", () => {
  const s2 = [...libAll];
  const input = split({ library: [...s2, lib(3, 1)], libSeasons: [2, 3] });
  const r = pickNext(cur(2, 7), today("lib3x1"), input);
  assert.equal(r?.kind, "lib");
  assert.equal(r && r.kind === "lib" ? r.id : null, "lib3x1");
});

test("normal show (no IPTV copy): exactly today's lookup", () => {
  const r = pickNext(cur(1, 1), today("lib1x2"), null);
  assert.deepEqual(r, { kind: "lib", id: "lib1x2", season: null, episode: null, name: "lib1x2" });
  assert.equal(pickNext(cur(1, 9), null, null), null);
});

test("split lookup gave nothing usable (empty IPTV episode list): today's lookup", () => {
  const r = pickNext(cur(2, 2), today("lib2x6"), split({ iptv: [] }));
  // with no IPTV episodes the merged list is the library's present ones: E6 follows E2 either way
  assert.equal(r?.kind, "lib");
  assert.equal(r && r.kind === "lib" ? r.id : null, "lib2x6");
  assert.equal(pickNext(cur(2, 2), today("lib2x6"), split({ iptv: null })) && "ok", "ok");
});

test("end of the whole show: no card", () => {
  assert.equal(pickNext(cur(2, 7), null, split()), null);
  assert.equal(pickNext(cur(2, 5), null, split({ library: [lib(2, 1), lib(2, 2), lib(2, 3, { virtual: true }), lib(2, 4, { virtual: true }), lib(2, 5, { virtual: true })] })), null);
});

test("the playing episode has no numbers: today's lookup (nothing can be placed)", () => {
  const r = pickNext({ season: null, episode: null }, today("lib2x6"), split());
  assert.equal(r?.kind, "lib");
  assert.equal(r && r.kind === "lib" ? r.id : null, "lib2x6");
});

test("an IPTV episode of a season the library has only fills a placeholder whose title agrees (as the series page)", () => {
  const named = libAll.map((l) => (l.episode === 3 ? { ...l, name: "The Banquet" } : l));
  const r = pickNext(cur(2, 2), today("lib2x6"), split({ library: named, iptv: [{ season: 2, episodes: [tv(3, { title: "A totally different name" })] }] }));
  assert.equal(r?.kind, "lib"); // E3 has no tile on the page, so it is not offered; E6 follows
});

test("end of episode: library next advances by itself, an IPTV next waits for a press, nothing next leaves", async () => {
  const { endAction } = await import("../src/lib/playerNext.ts");
  assert.equal(endAction({ lib: true, iptv: false, channel: false }), "advance");
  assert.equal(endAction({ lib: false, iptv: true, channel: false }), "wait");
  assert.equal(endAction({ lib: false, iptv: false, channel: false }), "exit");
  assert.equal(endAction({ lib: false, iptv: false, channel: true }), "advance"); // channel chain, as today
  assert.equal(endAction({ lib: false, iptv: true, channel: true }), "advance"); // a channel chain never goes through the IPTV next
});
