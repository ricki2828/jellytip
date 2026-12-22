import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { atTrailerEnd, previewStart, trailerEndOf, trailerStartMs, trailerStartOf, withTrailerStart } from "../src/lib/trailerStart.ts";
import { createResolver } from "../src/lib/trailerResolve.ts";
import { libraryTrailerUrl } from "../src/lib/heroRest.ts";

test("only a sane number is a start", () => {
  assert.equal(trailerStartMs(7500), 7500);
  assert.equal(trailerStartMs(0), 0);
  for (const v of [null, undefined, "7500", NaN, -1, 60_001, {}]) assert.equal(trailerStartMs(v), null);
});

test("the start rides in the address and reads back; unknown leaves the address alone", () => {
  assert.equal(withTrailerStart("/jf/Videos/a/stream?static=true", 7500), "/jf/Videos/a/stream?static=true#t=7.5");
  assert.equal(trailerStartOf("/jf/v?x=1#t=7.5"), 7500);
  assert.equal(withTrailerStart("/jf/v", null), "/jf/v");
  assert.equal(trailerStartOf("/jf/v"), null);
  assert.equal(withTrailerStart("/jf/v#t=3", 9000), "/jf/v#t=9");
});

test("known start: the browser opens there, no seek after the first picture", () => {
  assert.deepEqual(previewStart("/v#t=13.5", 120_000), { offsetMs: 13_500, seek: false });
  assert.deepEqual(previewStart("/v#t=0.5", NaN), { offsetMs: 500, seek: false });
});

test("a start in the last 10 s goes back to the top", () => {
  assert.deepEqual(previewStart("/v#t=25", 30_000), { offsetMs: 0, seek: true });
});

test("no start known: the fixed skip as before, short clips from the top", () => {
  assert.deepEqual(previewStart("/v", 120_000), { offsetMs: 6000, seek: true });
  assert.deepEqual(previewStart("/v", 20_000), { offsetMs: 0, seek: false });
  assert.deepEqual(previewStart("/v", NaN), { offsetMs: 0, seek: false });
});

test("an IPTV title's preview carries its start; the library-only hero rule still sees a library address", async () => {
  const path = "v1/iptv/img/trailer/movie-603.abc.mp4";
  const mk = (startMs: number | null | undefined) =>
    createResolver({ jf: async () => null, iptv: async () => ({ status: 200, trailer: path, startMs }), rel: (p) => `https://c/${p}` }).resolve({ kind: "iptv", id: "p:m:1" });
  assert.equal(await mk(8000), `https://c/${path}#t=8`);
  assert.equal(await mk(undefined), `https://c/${path}`);
  assert.equal(libraryTrailerUrl(withTrailerStart("/jf/Videos/a/stream", 8000), "/jf"), true);
});

test("the Trailer button's modal never gets the skipped address", () => {
  for (const f of ["../src/screens/Details.tsx", "../src/screens/iptv/IptvDetails.tsx"]) {
    const src = readFileSync(new URL(f, import.meta.url), "utf8");
    for (const m of src.matchAll(/setTrailerUrl\(([^)]*)\)|<TrailerModal[^>]*>/g)) assert.doesNotMatch(m[0], /withTrailerStart|playable|preview/);
  }
});

test("the end cards: carried beside the start, stopped at, never a stump", () => {
  assert.equal(withTrailerStart("/jf/v?x=1", 7500, 78_300), "/jf/v?x=1#t=7.5&end=78.3");
  assert.equal(withTrailerStart("/jf/v", null, 78_300), "/jf/v#end=78.3");
  assert.equal(trailerStartOf("/jf/v#t=7.5&end=78.3"), 7500);
  assert.equal(trailerStartOf("/jf/v#end=78.3"), null);
  assert.equal(trailerEndOf("/jf/v#end=78.3"), 78_300);
  assert.equal(trailerEndOf("/jf/v#t=7.5"), null);
  assert.equal(withTrailerStart("/jf/v", 20_000, 29_000), "/jf/v#t=20");
  assert.equal(withTrailerStart("/jf/v", 5000, null), "/jf/v#t=5");
  assert.equal(atTrailerEnd("/jf/v#t=7.5&end=78.3", 78.2), false);
  assert.equal(atTrailerEnd("/jf/v#t=7.5&end=78.3", 78.4), true);
  assert.equal(atTrailerEnd("/jf/v", 9999), false);
  assert.deepEqual(previewStart("/v#end=78.3", 120_000), { offsetMs: 6000, seek: true });
});

test("a library title: a companion that was slow once costs one fixed skip, not the session's", async () => {
  let trim: { startMs: number; endMs: number } | null = null;
  let asks = 0;
  const r = createResolver({ jf: async () => (asks++, "/jf/v"), jfTrim: async () => trim, iptv: async () => ({ status: 404 }), rel: (p) => p });
  assert.equal(await r.resolve({ kind: "jf", id: "a" }), "/jf/v");
  trim = { startMs: 7500, endMs: 78_300 };
  assert.equal(await r.resolve({ kind: "jf", id: "a" }), "/jf/v#t=7.5&end=78.3");
  assert.equal(asks, 1); // the library itself is asked once
  const none = createResolver({ jf: async () => null, jfTrim: async () => trim, iptv: async () => ({ status: 404 }), rel: (p) => p });
  assert.equal(await none.resolve({ kind: "jf", id: "a" }), null);
  const down = createResolver({ jf: async () => "/jf/v", jfTrim: async () => Promise.reject(new Error("x")), iptv: async () => ({ status: 404 }), rel: (p) => p });
  assert.equal(await down.resolve({ kind: "jf", id: "a" }), "/jf/v");
});
