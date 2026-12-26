import { test } from "node:test";
import assert from "node:assert/strict";
import { COUNT_SEC, countsDown, inEndCredits, showEndCard, startCount, tickCount, type EndState } from "../src/lib/episodeEnd.ts";

const seg = (s: number, e: number, kind = "credits") => [{ kind: kind as "credits", s, e }];

test("end credits: only a credits part in the last 15 percent", () => {
  assert.equal(inEndCredits(seg(2640, 2760), 2639, 2760), false);
  assert.equal(inEndCredits(seg(2640, 2760), 2640, 2760), true);
  assert.equal(inEndCredits(seg(2640, 2700), 2700, 2760), false); // a scene after the credits
  assert.equal(inEndCredits(seg(1300, 1400), 1350, 2760), false); // a wrong mark mid-episode
  assert.equal(inEndCredits(seg(2640, 2760, "preview"), 2650, 2760), false);
  assert.equal(inEndCredits(seg(10, 20), 15, 0), false);
});

test("the countdown follows playback", () => {
  let c = startCount(100);
  for (let i = 1; i <= 12; i++) c = tickCount(c, 100 + i * 0.25, false);
  assert.equal(c.left, COUNT_SEC - 3);
  assert.equal(tickCount(c, c.at, false).left, c.left); // paused or buffering
  const held = tickCount(c, c.at + 1, true);
  assert.equal(held.left, c.left); // menu open, screen off
  assert.equal(tickCount(held, held.at + 1, false).left, c.left - 1); // goes on from where it was held
  assert.equal(tickCount(c, c.at + 30, false).left, COUNT_SEC); // jumped on
  assert.equal(tickCount(c, c.at - 10, false).left, COUNT_SEC); // jumped back
  assert.equal(tickCount({ at: 5, left: 0.1 }, 5.25, false).left, 0);
});

const s: EndState = { upright: true, chained: false, hasNext: true, credits: true, marked: true, nearEnd: false, waiting: false, stayed: false };
test("when the card shows, and when it counts", () => {
  assert.equal(showEndCard(s), true);
  assert.equal(countsDown(s, true), true);
  assert.equal(countsDown(s, false), false); // internet TV waits for a press
  assert.equal(showEndCard({ ...s, credits: false, marked: false, nearEnd: true }), true);
  assert.equal(showEndCard({ ...s, credits: false, nearEnd: true }), false); // marked: not over the last scene, nor over one after the credits
  assert.equal(showEndCard({ ...s, credits: false, waiting: true }), true);
  assert.equal(countsDown({ ...s, credits: false, marked: false, nearEnd: true }, true), false); // no credits mark: the end of the file decides
  for (const no of [{ upright: false }, { chained: true }, { hasNext: false }, { stayed: true }, { credits: false }]) {
    assert.equal(showEndCard({ ...s, ...no }), false, JSON.stringify(no));
    assert.equal(countsDown({ ...s, ...no }, true), false, JSON.stringify(no));
  }
});
