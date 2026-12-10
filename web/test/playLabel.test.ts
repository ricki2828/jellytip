// The words on a Play button: Resume once something is part-watched, with the episode when it is one.
import { test } from "node:test";
import assert from "node:assert/strict";
import { playWord } from "../src/lib/playLabel.ts";
import { btnLabel } from "../src/lib/journeysV1.ts";

test("Play / Resume / Resume S2 E4", () => {
  assert.equal(playWord(false), "Play");
  assert.equal(playWord(false, 2, 4), "Play");
  assert.equal(playWord(true), "Resume");
  assert.equal(playWord(true, 2, 4), "Resume S2 E4");
  assert.equal(playWord(true, 0, 1), "Resume S0 E1");
  assert.equal(playWord(true, null, 4), "Resume");
});

test("the journey Play button says Resume for a part-watched step", () => {
  assert.equal(btnLabel("play", "Thief"), "▶ Play: Thief");
  assert.equal(btnLabel("play", "Thief", true), "▶ Resume: Thief");
});
