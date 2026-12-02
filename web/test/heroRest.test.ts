import { test } from "node:test";
import assert from "node:assert/strict";
import { holdLeftMs, MAX_REST_TRAILERS, mayAutoplay, REST_MS, restRemainingMs, startOffsetMs, TRAILER_HOLD_MS, trailerUrlAllowed } from "../src/lib/heroRest.ts";
import { heroPlaying, heroRestTrailers, heroSubscribe, noteHeroInput, noteRestTrailer, resetHeroTrailer, setHeroPlaying, setHeroSound } from "../src/lib/heroTrailer.ts";

test("hold: 20 s from the trailer's start, only for the slide it plays for", () => {
  assert.equal(TRAILER_HOLD_MS, 20_000);
  assert.equal(holdLeftMs(true, 1000, 1000), 20_000);
  assert.equal(holdLeftMs(true, 1000, 11_000), 10_000);
  assert.equal(holdLeftMs(true, 1000, 21_000), 0);
  assert.equal(holdLeftMs(true, 1000, 99_000), 0);
  assert.equal(holdLeftMs(false, 1000, 1000), 0);
  assert.equal(holdLeftMs(true, 5000, 1000), 20_000); // a start time in the future never holds longer than the cap
});

test("cap: three at-rest trailers per input, none under a screensaver", () => {
  assert.equal(MAX_REST_TRAILERS, 3);
  assert.equal(mayAutoplay(0), true);
  assert.equal(mayAutoplay(2), true);
  assert.equal(mayAutoplay(3), false);
  assert.equal(mayAutoplay(9), false);
  assert.equal(mayAutoplay(0, true), false);
});

test("start offset: 6 s past the logo, 0 for short / unknown clips, never past a quarter", () => {
  assert.equal(startOffsetMs(40_000), 6_000);
  assert.equal(startOffsetMs(30_000), 6_000);
  assert.equal(startOffsetMs(29_999), 0);
  assert.equal(startOffsetMs(12_000), 0);
  assert.equal(startOffsetMs(NaN), 0);
  assert.equal(startOffsetMs(Infinity), 0);
  assert.equal(startOffsetMs(0), 0);
});

test("trailer url: never an IPTV route, library and YouTube clips are fine", () => {
  assert.equal(trailerUrlAllowed("/jellyfin/Videos/abc/stream?Static=true&api_key=x"), true);
  assert.equal(trailerUrlAllowed("https://www.youtube.com/watch?v=abc"), true);
  assert.equal(trailerUrlAllowed("/jellytip-api/v1/iptv/vod/p1:m:42/trailer"), false);
  assert.equal(trailerUrlAllowed("https://host/jellytip-api/v1/iptv/stream/1"), false);
  assert.equal(trailerUrlAllowed("/jellytip-api/iptv/play?x=1"), false);
  assert.equal(trailerUrlAllowed("http://prov.example/iptv/play/42.ts"), false);
});

test("rest: quiet for REST_MS after the last input", () => {
  assert.equal(REST_MS, 2500);
  assert.equal(restRemainingMs(10_000, 10_000), 2500);
  assert.equal(restRemainingMs(11_000, 10_000), 1500);
  assert.equal(restRemainingMs(13_000, 10_000), 0);
  assert.equal(restRemainingMs(5_000, 10_000), 2500); // clock skew never waits longer than the rest delay
  assert.equal(restRemainingMs(10_000, 0), 0);
});

test("store: input resets the at-rest count and wakes listeners; playing is cleared only by its own owner", () => {
  resetHeroTrailer();
  let n = 0;
  heroSubscribe(() => n++);
  noteRestTrailer();
  noteRestTrailer();
  assert.equal(heroRestTrailers(), 2);
  noteHeroInput(5);
  assert.equal(heroRestTrailers(), 0);
  assert.equal(n, 1);
  noteHeroInput(6); // nothing to lift: no wake-up
  assert.equal(n, 1);
  const a = setHeroPlaying("a", 100);
  assert.deepEqual(heroPlaying(), { itemId: "a", startedAt: 100, sound: false });
  const b = setHeroPlaying("b", 200);
  a(); // the old one ending must not clear the new one
  assert.equal(heroPlaying()?.itemId, "b");
  setHeroSound("a", true); // not the playing one: ignored
  assert.equal(heroPlaying()?.sound, false);
  setHeroSound("b", true);
  assert.equal(heroPlaying()?.sound, true);
  b();
  assert.equal(heroPlaying(), null);
  resetHeroTrailer();
});
