// "Skip credits" on the IPTV episode player: the next episode comes from the series' own season list (lib/splitNext's merged list,
// IPTV only), never a second algorithm. Pure. Made-up ids (pp000001), no hosts.
import { test } from "node:test";
import assert from "node:assert/strict";
import { iptvNextAfter, iptvNextPath, wantsNextLookup } from "../src/lib/iptvNext.ts";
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
