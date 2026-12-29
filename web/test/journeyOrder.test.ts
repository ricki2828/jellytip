import { test } from "node:test";
import assert from "node:assert/strict";
import { applyStepOrder, canMoveReady, choiceLine, groupCounts, journeyGroups, moveKey, nothingReady, orderAfterMove, orderNote, PICK_ANY, readyLine, seenLast, stepStableKey, totalTime } from "../src/lib/journeyOrder.ts";
import type { JvStep } from "../src/lib/journeysV1.ts";

const mk = (title: string, source: JvStep["source"], tmdbId: number): JvStep => ({
  n: tmdbId,
  tmdbId,
  title,
  year: 1990,
  runtimeMin: 110,
  rating: 7.5,
  why: null,
  source,
  itemId: source === "library" ? `jf-${tmdbId}` : null,
  iptv: source === "iptv" ? { id: `vod-${tmdbId}`, kind: "movie", backdrop: null, poster: null, resume: 0 } : null,
  seen: false,
  skipped: false,
  rewatch: false,
  poster: null,
  backdrop: null,
});

test("applyStepOrder respects saved custom order, ignores removed keys, and appends newly added steps", () => {
  const steps = [mk("A", "library", 10), mk("B", "library", 20), mk("C", "iptv", 30)];
  const indexed = steps.map((step, origIndex) => ({ step, origIndex, key: stepStableKey(step, origIndex) }));
  const out = applyStepOrder(indexed, ["tmdb:30", "tmdb:999", "tmdb:10"]);
  assert.deepEqual(
    out.map((x) => x.step.title),
    ["C", "A", "B"],
  );
});

test("moveKey shifts a step earlier/later cleanly and returns null at boundaries", () => {
  assert.equal(moveKey(["a", "b", "c"], 0, -1), null);
  assert.equal(moveKey(["a", "b", "c"], 2, 1), null);
  assert.deepEqual(moveKey(["a", "b", "c"], 1, -1), ["b", "a", "c"]);
  assert.deepEqual(moveKey(["a", "b", "c"], 1, 1), ["a", "c", "b"]);
});

const seen = (st: JvStep): JvStep => ({ ...st, seen: true });
const titles = (xs: { step: JvStep }[]) => xs.map((x) => x.step.title).join("");

test("every film is in one group: ready (skipped last), watched, not in the library", () => {
  const steps = [seen(mk("A", "library", 1)), { ...mk("B", "iptv", 2), skipped: true }, mk("C", "gettable", 3), mk("D", "library", 4), seen(mk("E", "missing", 5)), mk("F", "missing", 6)];
  const g = journeyGroups(steps, null);
  assert.deepEqual([titles(g.ready), titles(g.watched), titles(g.missing)], ["DB", "AE", "CF"]);
  assert.deepEqual(g.ready.map((x) => x.origIndex), [3, 1]); // the indices stay the server's
  assert.equal(groupCounts(g), "6 films · 2 unseen ready · 2 watched · 2 not in library");
  assert.equal(readyLine(g.ready), "2 unseen (3h 40m total)");
  assert.equal(titles(journeyGroups([1, 2, 3].map((n) => mk("ABC"[n - 1], "library", n)), ["tmdb:3", "tmdb:1"]).ready), "CAB");
  assert.deepEqual(seenLast(steps), [1, 2, 3, 5, 0, 4]);
});

test("any unseen film may be picked, except in a real series, which says where it goes on", () => {
  const two = journeyGroups([mk("A", "library", 1), mk("B", "library", 2)], null);
  assert.equal(choiceLine("list", two), PICK_ANY);
  assert.equal(choiceLine("franchise", two), null);
  assert.equal(choiceLine("list", journeyGroups([mk("A", "library", 1)], null)), null);
  assert.equal(orderNote("list", [mk("A", "library", 1), mk("B", "library", 2)]), null);
  assert.equal(orderNote("franchise", [seen(mk("A", "library", 1)), mk("B", "library", 2), mk("C", "library", 3)]), "These films follow each other: start with B");
  assert.equal(orderNote("franchise", [mk("A", "missing", 1), mk("B", "library", 2)]), "These films follow each other. A comes first, and it is not in the library.");
});

test("the total time counts a few unknown lengths as the average, and says nothing when too many are unknown", () => {
  const films = (known: number, all: number) => journeyGroups(Array.from({ length: all }, (_, i) => ({ ...mk("x", "library", i + 1), runtimeMin: i < known ? 120 : null })), null).ready;
  assert.equal(totalTime(films(4, 4)), "8h total");
  assert.equal(totalTime(films(3, 4)), "about 8h total");
  assert.equal(totalTime(films(2, 4)), null);
  assert.equal(totalTime(films(1, 1)), "2h");
});

test("nothing ready: the page says why, and what to do", () => {
  const say = (...s: JvStep[]) => nothingReady(journeyGroups(s, null))[0];
  assert.equal(say(seen(mk("A", "library", 1))), "You have watched every film here");
  assert.equal(say(), "This journey has no films");
  assert.match(nothingReady(journeyGroups([mk("A", "gettable", 1)], null))[1], /Request one below/);
  assert.match(nothingReady(journeyGroups([mk("A", "missing", 1)], null))[1], /when it is in the library/);
});

test("a ready film moves among its neighbours only, and every other film keeps its place", () => {
  const steps = [mk("A", "library", 1), seen(mk("S", "library", 9)), mk("B", "library", 2), { ...mk("C", "library", 3), skipped: true }];
  const { ready } = journeyGroups(steps, null);
  assert.deepEqual(ready.map((_, i) => canMoveReady(ready, i, 1)), [true, false, false]);
  assert.deepEqual(ready.map((_, i) => canMoveReady(ready, i, -1)), [false, true, false]);
  assert.equal(canMoveReady(ready, -1, 1), false);
  const moved = orderAfterMove(steps, null, ["tmdb:2", "tmdb:1", "tmdb:3"]);
  assert.deepEqual(moved, ["tmdb:2", "tmdb:9", "tmdb:1", "tmdb:3"]);
  assert.equal(titles(journeyGroups(steps, moved).ready), "BAC");
  assert.equal(orderAfterMove(steps, moved, ["tmdb:1", "tmdb:2", "tmdb:3"]), null); // back to the journey's own order
  // A skipped film shows last but keeps its own place in the order: a move and its undo end at the journey's own order
  const some = [{ ...mk("S", "library", 5), skipped: true }, mk("A", "library", 1), mk("B", "library", 2)];
  const once = orderAfterMove(some, null, ["tmdb:2", "tmdb:1", "tmdb:5"]);
  assert.deepEqual(once, ["tmdb:5", "tmdb:2", "tmdb:1"]);
  assert.equal(orderAfterMove(some, once, ["tmdb:1", "tmdb:2", "tmdb:5"]), null);
});
