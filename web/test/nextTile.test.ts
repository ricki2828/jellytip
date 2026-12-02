// Home Next Up over a split series: the tile comes from the server's claimed next episode (F3, 2-Dec-2026).
import { test } from "node:test";
import assert from "node:assert/strict";
import { claimedLibraryIds, failedSettle, settleNext, type NextItem } from "../src/lib/nextTile.ts";
import { parseContinue, type ContinueEntry } from "../src/lib/continue.ts";
import type { SeriesNextClaim } from "../src/lib/splitNext.ts";

const SER = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
const OTHER = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
const ep = (id: string, o: { series?: string; played?: boolean; pos?: number } = {}): NextItem & { name: string } => ({
  Id: id,
  name: id,
  SeriesId: o.series ?? SER,
  UserData: { Played: !!o.played, PlaybackPositionTicks: o.pos ?? 0 },
});
const claim = (source: SeriesNextClaim["source"], id: string | null, season = 2, episode = 3): SeriesNextClaim => ({ source, id, season, episode, inProgress: false });
const claims = (c: SeriesNextClaim, series = SER) => new Map([[series, c]]);
const iptv = (id: string, lib: string | null = SER): ContinueEntry => parseContinue({ items: [{ source: "iptv", kind: "episode", id, title: id, seriesLibraryId: lib ?? undefined }] })[0]!;
const ids = (r: { next: NextItem[] }) => r.next.map((i) => i.Id);

test("no claim (IPTV side unknown, errored, or not a split series): the library answer stays exactly as it was", () => {
  const n = [ep("lib6")];
  const r = settleNext(n, [iptv("tv:e:3", null)], new Map());
  assert.deepEqual(ids(r), ["lib6"]);
  assert.equal(r.inx.length, 1);
  // a claim for ANOTHER series leaves this one alone
  assert.deepEqual(ids(settleNext(n, [], claims(claim("iptv", "tv:e:9"), OTHER))), ["lib6"]);
});

test("last watched in the library, the next is on IPTV: Jellyfin's tile goes, the server's IPTV entry is the tile", () => {
  const r = settleNext([ep("lib6")], [iptv("tv:e:3")], claims(claim("iptv", "tv:e:3")));
  assert.deepEqual(ids(r), []);
  assert.deepEqual(r.inx.map((e) => e.id), ["tv:e:3"]);
});

test("last watched on IPTV, the next is in the library: Jellyfin's pick (watched on IPTV) is replaced by the claimed library episode", () => {
  // Jellyfin says lib3 (library never saw it watched); IPTV watched it; the real next is lib4
  const resolved = new Map([["lib4", ep("lib4")]]);
  const r = settleNext([ep("lib3")], [], claims(claim("library", "lib4", 2, 4)), resolved);
  assert.deepEqual(ids(r), ["lib4"]);
});

test("the claim is Jellyfin's own next-up: kept, nothing to fetch", () => {
  const c = claims(claim("library", "lib3"));
  assert.deepEqual(claimedLibraryIds([ep("lib3")], c), []);
  assert.deepEqual(ids(settleNext([ep("lib3")], [], c)), ["lib3"]);
});

test("a claimed library episode Jellyfin's NextUp did not return at all still gets its tile", () => {
  const c = claims(claim("library", "lib4"));
  assert.deepEqual(claimedLibraryIds([], c), ["lib4"]);
  assert.deepEqual(ids(settleNext([], [], c, new Map([["lib4", ep("lib4")]]))), ["lib4"]);
});

test("season boundary: the claim names S3E1 in the library after S2's last (Jellyfin's NextUp skipped to S3E2)", () => {
  const r = settleNext([ep("s3e2")], [], claims(claim("library", "s3e1", 3, 1)), new Map([["s3e1", ep("s3e1")]]));
  assert.deepEqual(ids(r), ["s3e1"]);
});

test("the next exists on both sides: the library copy (the server's claim names it) is the tile; the IPTV entry for it is dropped", () => {
  const r = settleNext([ep("lib5")], [iptv("tv:e:5")], claims(claim("library", "lib5", 2, 5)));
  assert.deepEqual(ids(r), ["lib5"]);
  assert.deepEqual(r.inx, []);
});

test("everything watched (finished claim): no tile on either side, never a watched episode", () => {
  const r = settleNext([ep("lib9")], [iptv("tv:e:9")], claims(claim(null, null)));
  assert.deepEqual(ids(r), []);
  assert.deepEqual(r.inx, []);
});

test("a stale library claim (the fetched episode is watched) gives no tile", () => {
  const r = settleNext([ep("lib3")], [], claims(claim("library", "lib4")), new Map([["lib4", ep("lib4", { played: true })]]));
  assert.deepEqual(ids(r), []);
});

test("claimed library episode missing (404 / not visible) or not fetched yet (error): nothing is invented, Jellyfin's wrong pick stays out", () => {
  assert.deepEqual(ids(settleNext([ep("lib3")], [], claims(claim("library", "lib4")), new Map([["lib4", "missing"]]))), []);
  assert.deepEqual(ids(settleNext([ep("lib3")], [], claims(claim("library", "lib4")))), []);
});

test("a fetched episode of another series is never used", () => {
  assert.deepEqual(ids(settleNext([ep("lib3")], [], claims(claim("library", "lib4")), new Map([["lib4", ep("lib4", { series: OTHER })]]))), []);
});

test("kids / hidden channels: an IPTV claim with no entry from the server (it dropped what cannot be played) invents no tile", () => {
  const r = settleNext([ep("lib6")], [], claims(claim("iptv", "tv:e:3")));
  assert.deepEqual(ids(r), []);
  assert.deepEqual(r.inx, []);
});

test("a server IPTV entry that is not the claimed episode is dropped for a claimed series (watched / stale)", () => {
  const r = settleNext([], [iptv("tv:e:2"), iptv("tv:e:3")], claims(claim("iptv", "tv:e:3")));
  assert.deepEqual(r.inx.map((e) => e.id), ["tv:e:3"]);
});

test("IPTV entries of a series with no claim, or with no library link, are untouched", () => {
  const r = settleNext([], [iptv("tv:e:1", OTHER), iptv("tv:e:7", null)], claims(claim("library", "lib4")));
  assert.deepEqual(r.inx.map((e) => e.id), ["tv:e:1", "tv:e:7"]);
});

test("a started episode (resume point) is a Continue entry and is never hidden or replaced here", () => {
  const r = settleNext([ep("lib3", { pos: 600 })], [], claims(claim("iptv", "tv:e:3")));
  assert.deepEqual(ids(r), ["lib3"]);
});

test("ids compare dashless and case-insensitive", () => {
  const dashed = "AAAAAAAA-AAAA-AAAA-AAAA-AAAAAAAAAAAA";
  const r = settleNext([{ ...ep("LIB-3"), SeriesId: dashed }], [], new Map([[SER.replace(/a/g, "a"), claim("library", "lib3")]]));
  assert.deepEqual(ids(r), ["LIB-3"]);
});

test("claimedLibraryIds: only library claims not already Jellyfin's pick", () => {
  const m = new Map<string, SeriesNextClaim>([
    [SER, claim("library", "lib4")],
    [OTHER, claim("iptv", "tv:e:1")],
    ["cccccccccccccccccccccccccccccccc", claim(null, null)],
  ]);
  assert.deepEqual(claimedLibraryIds([ep("lib3")], m), ["lib4"]);
});

test("failedSettle (the fallback when settling throws): still settled against the claims, with nothing resolved; never Jellyfin's raw list", () => {
  // Jellyfin's pick lib3 is the one watched on IPTV; the claim names lib4, which could not be fetched
  const r = failedSettle([ep("lib3")], [iptv("tv:e:2")], claims(claim("library", "lib4")));
  assert.deepEqual(ids(r), []);
  assert.deepEqual(r.inx, []);
  assert.equal(r.ok, false);
  // no claims: the library answer as it was
  assert.deepEqual(ids(failedSettle([ep("lib3")], [], new Map())), ["lib3"]);
});
