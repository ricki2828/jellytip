import { test } from "node:test";
import assert from "node:assert/strict";
import { holdLeftFor, holdLeftMs, libraryTrailerUrl, soundHoldDeadline, MAX_REST_TRAILERS, mayAutoplay, REST_MS, restRemainingMs, startOffsetMs, TRAILER_HOLD_MS, trailerUrlAllowed } from "../src/lib/heroRest.ts";
import { heroLastInputAt, heroPlaying, resetHeroTrailer, resetHeroTrailerForTest, heroRestTrailers, heroSubscribe, noteHeroInput, noteRestTrailer, setHeroPlaying, setHeroSound } from "../src/lib/heroTrailer.ts";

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
  resetHeroTrailerForTest();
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
  const a = setHeroPlaying("a", { now: 100 });
  assert.deepEqual(heroPlaying(), { itemId: "a", startedAt: 100, sound: false, deadline: 100 + 60_000 });
  const b = setHeroPlaying("b", { now: 200 });
  a(); // the old one ending must not clear the new one
  assert.equal(heroPlaying()?.itemId, "b");
  setHeroSound("a", true); // not the playing one: ignored
  assert.equal(heroPlaying()?.sound, false);
  setHeroSound("b", true);
  assert.equal(heroPlaying()?.sound, true);
  b();
  assert.equal(heroPlaying(), null);
  resetHeroTrailerForTest();
});

test("rest path: library clips only, under the Jellyfin base", () => {
  assert.equal(libraryTrailerUrl("/jellyfin/Videos/t1/stream?Static=true", "/jellyfin"), true);
  assert.equal(libraryTrailerUrl("https://seed.example/jellyfin/Videos/t1/stream", "https://seed.example/jellyfin"), true);
  for (const bad of ["/jellytip-api/v1/iptv/img/trailer/movie-1.s.mp4", "/jellytip-api/v1/iptv/play?x=1", "https://prov.example/t.mp4", "/jellyfinx/Videos/t1", "/jellyfin/../v1/iptv/play", "https://www.youtube.com/watch?v=1"])
    assert.equal(libraryTrailerUrl(bad, "/jellyfin"), false, bad);
});

test("sound hold backstop: clip length past the offset plus 10 s, 60 s when unknown", () => {
  assert.equal(soundHoldDeadline(1000, 40_000, 6_000), 1000 + 34_000 + 10_000);
  assert.equal(soundHoldDeadline(1000, 12_000, 0), 1000 + 12_000 + 10_000);
  assert.equal(soundHoldDeadline(1000, NaN, 0), 1000 + 60_000);
  assert.equal(soundHoldDeadline(1000, Infinity, 0), 1000 + 60_000);
  const mute = { startedAt: 1000, sound: false, deadline: 50_000 };
  assert.equal(holdLeftFor(mute, 11_000), 10_000); // muted: the 20 s hold
  assert.equal(holdLeftFor({ ...mute, sound: true }, 11_000), 39_000); // sound: until the backstop
  assert.equal(holdLeftFor({ ...mute, sound: true }, 60_000), 0);
});

test("store: a subscriber that re-subscribes itself during emit does not loop", () => {
  resetHeroTrailerForTest();
  let calls = 0;
  let off = () => {};
  const again = () => {
    calls++;
    off();
    off = heroSubscribe(again); // what Home's hold does on every wake-up
  };
  off = heroSubscribe(again);
  noteRestTrailer();
  noteHeroInput(1); // emits once
  assert.equal(calls, 1);
  const c = setHeroPlaying("x", { now: 5 });
  assert.equal(calls, 2);
  c();
  assert.equal(calls, 3);
  off();
  resetHeroTrailerForTest();
});

test("session reset: playing, count and input are cleared and listeners told", () => {
  resetHeroTrailerForTest();
  let n = 0;
  heroSubscribe(() => n++);
  noteRestTrailer();
  noteHeroInput(7);
  setHeroPlaying("x", { now: 9 });
  const before = n;
  resetHeroTrailer(true); // what the jellytip-session event runs
  assert.equal(heroPlaying(), null);
  assert.equal(heroRestTrailers(), 0);
  assert.equal(heroLastInputAt(), 0);
  assert.equal(n, before + 1);
  resetHeroTrailerForTest();
});
