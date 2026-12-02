// The split-next flow's gates: who may ask, and what is asked (requests counted through injected deps).
import { test } from "node:test";
import assert from "node:assert/strict";
import { createSplitNextFor, isLimitedPolicy, type FlowDeps, type FlowItem } from "../src/lib/splitNextFlow.ts";
import type { LibEpisode } from "../src/lib/playerNext.ts";

const it = (season: number, episode: number): FlowItem => ({ Id: `l${season}x${episode}`, SeriesId: "S", ParentIndexNumber: season, IndexNumber: episode, Name: `Episode ${episode}` });
const eps = [it(2, 1), it(2, 2), { ...it(2, 3), Name: "gap" }, it(2, 6)];
const lib = (e: FlowItem): LibEpisode => ({ id: e.Id, season: e.ParentIndexNumber ?? null, episode: e.IndexNumber ?? null, name: e.Name, played: false, positionTicks: 0, virtual: e.Name === "gap" });
const tv = (n: number) => ({ id: `pp1:e:${n}`, episodeId: String(n), episode: n, title: n === 3 ? "gap" : `Episode ${n}`, played: false, progress: null });

function deps(o: { iptv?: boolean; limited?: boolean; vod?: boolean; fail?: boolean } = {}) {
  const calls: string[] = [];
  const d: FlowDeps<FlowItem> = {
    hasIptv: async () => (calls.push("hasIptv"), o.iptv ?? true),
    limited: async () => (calls.push("limited"), o.limited ?? false),
    series: async () => (calls.push("series"), { Name: "Show", tmdb: "1" }),
    iptvSeries: async () => (calls.push("iptvSeries"), o.fail ? Promise.reject(new Error("503")) : o.vod === false ? null : { id: "pp1:s:2", title: "Show", seasons: [{ season: 2, episodes: [tv(3), tv(4), tv(5)] }] }),
    episodes: async () => (calls.push("episodes"), eps),
    seasons: async () => (calls.push("seasons"), [2]),
    toLib: lib,
  };
  return { d, calls };
}

test("a person with no IPTV: zero extra requests (not even the series item)", async () => {
  const { d, calls } = deps({ iptv: false });
  assert.equal(await createSplitNextFor(d)(it(2, 2), it(2, 3)), null);
  assert.deepEqual(calls, ["hasIptv"]);
});

test("a limited (kid) profile: no split lookup at all, even with IPTV", async () => {
  const { d, calls } = deps({ limited: true });
  assert.equal(await createSplitNextFor(d)(it(2, 2), it(2, 6)), null);
  assert.deepEqual(calls, ["hasIptv", "limited"]);
});

test("a person with IPTV and no IPTV copy of the show: stops after the IPTV lookup (no episode list asked)", async () => {
  const { d, calls } = deps({ vod: false });
  assert.equal(await createSplitNextFor(d)(it(2, 2), it(2, 6)), null);
  assert.deepEqual(calls, ["hasIptv", "limited", "series", "iptvSeries"]);
});

test("a failing lookup answers null (today's lookup stays), never throws", async () => {
  const { d } = deps({ fail: true });
  assert.equal(await createSplitNextFor(d)(it(2, 2), it(2, 6)), null);
});

test("an IPTV person on a split show: the IPTV episode follows the last library one", async () => {
  const { d } = deps();
  const r = await createSplitNextFor(d)(it(2, 2), it(2, 6));
  assert.equal(r?.iptv?.episodeId, "pp1:e:3");
});

test("a limited policy is a parental ceiling, blocked tags or no-unrated; an open profile or no policy is not", () => {
  assert.equal(isLimitedPolicy({ MaxParentalRating: 10 }), true);
  assert.equal(isLimitedPolicy({ MaxParentalRating: 0 }), true);
  assert.equal(isLimitedPolicy({ BlockedTags: ["x"] }), true);
  assert.equal(isLimitedPolicy({ BlockUnratedItems: ["Movie"] }), true);
  assert.equal(isLimitedPolicy({ MaxParentalRating: null, BlockedTags: [], BlockUnratedItems: [] }), false);
  assert.equal(isLimitedPolicy(undefined), false);
});
