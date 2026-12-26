import { test } from "node:test";
import assert from "node:assert/strict";
import { firstShown, otherProgress, ownProgress, seasonFacts } from "../src/lib/showProgress.ts";

const ep = (played: boolean, min: number | null = 45, at = 0) => ({ played, seconds: min == null ? null : min * 60, position: at * 60 });

test("own progress counts the started episode's rest", () => {
  assert.equal(ownProgress([ep(true), ep(true), ep(false, 45, 15), ep(false, 50)]), "2 of 4 watched (1h 20m left)");
  assert.equal(ownProgress([ep(false, 45, 15)]), "0 of 1 watched (30m left)");
});

test("own progress: nothing begun says so, all seen says so, an unknown length drops the time", () => {
  assert.equal(ownProgress([ep(false), ep(false)]), "not started");
  assert.equal(ownProgress([]), null);
  assert.equal(ownProgress([ep(true), ep(true)]), "all 2 watched");
  assert.equal(ownProgress([ep(true), ep(false, null)]), "1 of 2 watched");
});

const o = { files: 6, unplayed: 6, played: false, at: null, seasons: 1 };
test("others: the started episode first, then the count, and nobody who has not begun", () => {
  assert.equal(otherProgress({ ...o, unplayed: 4, at: { season: 1, episode: 3, leftS: 18 * 60 } }), "2 watched, 18m left on E3");
  assert.equal(otherProgress({ ...o, at: { season: 1, episode: 1, leftS: 1500 } }), "25m left on E1");
  assert.equal(otherProgress({ ...o, seasons: 2, at: { season: 2, episode: 3, leftS: null } }), "started S2 E3");
  assert.equal(otherProgress({ ...o, unplayed: 2 }), "4 watched");
  assert.equal(otherProgress({ ...o, played: true, unplayed: 0 }), "watched it all");
  assert.equal(otherProgress(o), null);
  assert.equal(otherProgress({ ...o, unplayed: undefined }), null);
  assert.equal(otherProgress({ ...o, files: 2, unplayed: 6 }), null); // counts that do not fit say nothing
});

test("season line", () => {
  assert.equal(seasonFacts([2700, 2700]), "2 episodes · 1h 30m total");
  assert.equal(seasonFacts([2700, null]), "2 episodes");
  assert.equal(seasonFacts([null]), "1 episode");
});

test("a long season opens far enough for the next episode", () => {
  assert.equal(firstShown(15, 0), 15);
  assert.equal(firstShown(40, -1), 12);
  assert.equal(firstShown(40, 20), 24);
  assert.equal(firstShown(40, 39), 40);
});
