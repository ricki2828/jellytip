// "Skip credits" on the IPTV episode player: the next episode comes from the series' own season list (lib/splitNext's merged list,
// IPTV only), never a second algorithm. Pure. Made-up ids (pp000001), no hosts.
import { test } from "node:test";
import assert from "node:assert/strict";
import { creditsStartAt, endedWatched, finalProgress, leavingDue, iptvNextAfter, iptvNextPath, iptvNextRoute, reportBlocked, wantsNextLookup } from "../src/lib/iptvNext.ts";
import { skipAction } from "../src/lib/skipParts.ts";
import type { VodEpisode } from "../src/lib/iptvVod.ts";

const ep = (s: number, e: number, o: Partial<VodEpisode> = {}): VodEpisode => ({ id: `pp000001:e:${s}x${e}`, episodeId: `${s}x${e}`, episode: e, title: `Ep ${e}`, ...o });
const seasons = [
  { season: 1, episodes: [ep(1, 1), ep(1, 2), ep(1, 3)] },
  { season: 2, episodes: [ep(2, 1), ep(2, 2)] },
];

test("has a next episode: names it", () => {
  const n = iptvNextAfter(seasons, "pp000001:e:1x1");
  assert.deepEqual([n?.season, n?.episode, n?.id], [1, 2, "pp000001:e:1x2"]);
});

test("last of a season: first of the next season", () => {
  const n = iptvNextAfter(seasons, "pp000001:e:1x3");
  assert.deepEqual([n?.season, n?.episode, n?.id], [2, 1, "pp000001:e:2x1"]);
});

test("seasons out of order and gaps still follow (season, episode) order", () => {
  const s = [{ season: 3, episodes: [ep(3, 1)] }, { season: 1, episodes: [ep(1, 2), ep(1, 1)] }];
  assert.equal(iptvNextAfter(s, "pp000001:e:1x2")?.id, "pp000001:e:3x1");
});

test("last of the show: none", () => assert.equal(iptvNextAfter(seasons, "pp000001:e:2x2"), null));
test("unknown list, empty list, unknown episode: none", () => {
  assert.equal(iptvNextAfter(null, "pp000001:e:1x1"), null);
  assert.equal(iptvNextAfter([], "pp000001:e:1x1"), null);
  assert.equal(iptvNextAfter(seasons, "pp000001:e:9x9"), null);
  assert.equal(iptvNextAfter(seasons, undefined), null);
});
test("specials (season 0) never lead on", () => {
  const s = [{ season: 0, episodes: [ep(0, 1)] }, ...seasons];
  assert.equal(iptvNextAfter(s, "pp000001:e:0x1"), null);
});

test("a resume point on the next episode is carried (as the series page)", () => {
  const s = [{ season: 1, episodes: [ep(1, 1), ep(1, 2, { progress: { position: 600, duration: 2400, played: false } })] }];
  assert.equal(iptvNextAfter(s, "pp000001:e:1x1")?.resumeAt, 600);
});

test("path: the series page's route, series copy kept, title and resume", () => {
  const n = iptvNextAfter(seasons, "pp000001:e:1x3")!;
  assert.equal(iptvNextPath("pp000001:s:7", "Some Show", n), "/iptv/play?series=pp000001%3As%3A7&episode=pp000001%3Ae%3A2x1&t=Some%20Show%20%C2%B7%20S2%20E1");
  const r = iptvNextPath("pp000001:s:7", "Some Show", { ...n, resumeAt: 90 });
  assert.ok(r.endsWith("&resume=90"));
});

test("lookup is asked only for an episode with a credits part", () => {
  assert.equal(wantsNextLookup({ series: "a", episode: "b" }, [{ kind: "credits", s: 100, e: 200 }]), true);
  assert.equal(wantsNextLookup({ series: "a", episode: "b" }, [{ kind: "intro", s: 1, e: 50 }]), false);
  assert.equal(wantsNextLookup({ series: "a", episode: "b" }, []), false);
  assert.equal(wantsNextLookup({ vod: "pp000001:m:1" }, [{ kind: "credits", s: 100, e: 200 }]), false); // a film
  assert.equal(wantsNextLookup({ channel: "c1" }, [{ kind: "credits", s: 100, e: 200 }]), false);
});

test("button: with a next the credits press is 'next', without it seeks as today", () => {
  const seg = { kind: "credits" as const, s: 100, e: 200 };
  assert.deepEqual(skipAction(seg, !!iptvNextAfter(seasons, "pp000001:e:1x1"), 210), { kind: "next" });
  assert.deepEqual(skipAction(seg, !!iptvNextAfter(seasons, "pp000001:e:2x2"), 210), { kind: "seek", to: 200 });
});

const libEp = (s: number, e: number, o: Record<string, unknown> = {}) => ({ id: `lib${s}x${e}`, season: s, episode: e, name: `Ep ${e}`, played: false, ...o });

test("library copy wins the slot: the press goes to the library player", () => {
  // library has S1 whole; IPTV has S1 too: after S1E1 (playing on IPTV) the next is the library's S1E2
  const lib = { episodes: [libEp(1, 1), libEp(1, 2), libEp(1, 3)], seasons: [1] };
  assert.equal(iptvNextRoute("pp000001:s:7", "Some Show", "pp000001:e:1x1", seasons, lib), "/play/lib1x2");
});

test("library has a placeholder only: IPTV fills it (an IPTV route)", () => {
  const lib = { episodes: [libEp(1, 1), libEp(1, 2, { virtual: true, name: "Ep 2" }), libEp(1, 3)], seasons: [1] };
  assert.match(iptvNextRoute("pp000001:s:7", "Some Show", "pp000001:e:1x1", seasons, lib)!, /^\/iptv\/play\?series=.*episode=pp000001%3Ae%3A1x2/);
});

test("IPTV-only show / no library copy / failed library lookup: IPTV next as before", () => {
  const want = "/iptv/play?series=pp000001%3As%3A7&episode=pp000001%3Ae%3A1x2&t=Some%20Show%20%C2%B7%20S1%20E2";
  assert.equal(iptvNextRoute("pp000001:s:7", "Some Show", "pp000001:e:1x1", seasons, null), want);
  assert.equal(iptvNextRoute("pp000001:s:7", "Some Show", "pp000001:e:1x1", seasons, { episodes: [], seasons: [] }), want);
  assert.equal(iptvNextRoute("pp000001:s:7", "Some Show", "pp000001:e:2x2", seasons, null), null);
});

const K = "pp000001:e:1x3";
test("credits from 85% of the length: watched at full length; the boundary is inclusive", () => {
  assert.deepEqual(finalProgress({ key: K, pos: 2300, dur: 2400, creditsStart: 2300, skip: false }), { pos: 2400, dur: 2400, played: true });
  assert.deepEqual(finalProgress({ key: K, pos: 2040, dur: 2400, creditsStart: 2040, skip: false })?.played, true); // exactly 0.85
  assert.deepEqual(finalProgress({ key: K, pos: 2039, dur: 2400, creditsStart: 2039, skip: false }), { pos: 2039, dur: 2400, played: false });
});
test("a wrong mid-episode credits marker saves the real position, not played", () => {
  assert.deepEqual(finalProgress({ key: K, pos: 900.6, dur: 2400, creditsStart: 880, skip: false }), { pos: 900, dur: 2400, played: false });
});
test("plain exit (no credits press): real position, under 5 s nothing", () => {
  assert.deepEqual(finalProgress({ key: K, pos: 1200, dur: 2400, creditsStart: null, skip: false }), { pos: 1200, dur: 2400, played: false });
  assert.equal(finalProgress({ key: K, pos: 3, dur: 2400, creditsStart: null, skip: false }), null);
});
test("nothing for no key, no length, a channel or a growing recording", () => {
  assert.deepEqual(finalProgress({ key: K, pos: 900.6, dur: 0, creditsStart: 880, skip: false }), { pos: 900, dur: 0, played: false }); // length unknown: the place, never "watched"
  assert.equal(finalProgress({ key: null, pos: 900, dur: 2400, creditsStart: null, skip: false }), null);
  assert.equal(finalProgress({ key: K, pos: 3, dur: 0, creditsStart: null, skip: false }), null);
  assert.equal(finalProgress({ key: K, pos: 900, dur: 2400, creditsStart: null, skip: true }), null);
});
test("creditsStartAt: the credits part the position is in", () => {
  const skip = [{ kind: "intro" as const, s: 1, e: 50 }, { kind: "credits" as const, s: 2300, e: 2400 }];
  assert.equal(creditsStartAt(skip, 2310), 2300);
  assert.equal(creditsStartAt(skip, 20), null);
  assert.equal(creditsStartAt(null, 20), null);
});
test("reportBlocked: own report skipped after the final one; another episode reports", () => {
  assert.equal(reportBlocked("a", "a"), true);
  assert.equal(reportBlocked("b", "a"), false);
  assert.equal(reportBlocked("a", null), false);
});

test("credits press: the end signal follows the saved decision (mid-episode marker = not finished)", () => {
  const K = "k";
  assert.equal(endedWatched(finalProgress({ key: K, pos: 900, dur: 2400, creditsStart: 880, skip: false })), false);
  assert.equal(endedWatched(finalProgress({ key: K, pos: 2300, dur: 2400, creditsStart: 2300, skip: false })), true);
  assert.equal(endedWatched(finalProgress({ key: K, pos: 2300, dur: 2400, creditsStart: 2300, skip: true })), false); // nothing saved
  assert.equal(endedWatched(null), false);
});

test("leaving report: once per place (visibilitychange then pagehide), again after moving", () => {
  const a = leavingDue(null, "k", 900.4);
  assert.equal(a, "k@900");
  assert.equal(leavingDue(a, "k", 900.9), null);
  assert.equal(leavingDue(a, "k", 931), "k@931");
  assert.equal(leavingDue(a, "other", 900), "other@900");
});
