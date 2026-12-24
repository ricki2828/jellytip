import { test } from "node:test";
import assert from "node:assert/strict";
import { applyStepOrder, canMove, isPlayableStep, moveKey, partitionSteps, seenLast, stepStableKey } from "../src/lib/journeyOrder.ts";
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

test("partitionSteps separates playable (library + iptv) from missing/gettable so filmstrip stays uncluttered", () => {
  const steps: JvStep[] = [
    mk("Le Samourai", "library", 1),
    mk("Manhunter", "gettable", 2),
    mk("Thief", "iptv", 3),
    mk("Missing Film", "missing", 4),
    mk("Heat", "library", 5),
  ];
  assert.equal(isPlayableStep(steps[0]), true);
  assert.equal(isPlayableStep(steps[1]), false);
  assert.equal(isPlayableStep(steps[2]), true);
  assert.equal(isPlayableStep(steps[3]), false);

  const { playable, unavailable } = partitionSteps(steps, null);
  assert.deepEqual(
    playable.map((x) => x.step.title),
    ["Le Samourai", "Thief", "Heat"],
  );
  assert.deepEqual(
    playable.map((x) => x.origIndex),
    [0, 2, 4],
  );
  assert.deepEqual(
    unavailable.map((x) => x.step.title),
    ["Manhunter", "Missing Film"],
  );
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

test("seen films go to the back of the strip, each group in its own order; the indices stay the server's", () => {
  const steps = [seen(mk("A", "library", 1)), mk("B", "iptv", 2), seen(mk("C", "iptv", 3)), mk("D", "library", 4)];
  const { playable } = partitionSteps(steps, null);
  assert.equal(titles(playable), "BDAC");
  assert.deepEqual(playable.map((x) => x.origIndex), [1, 3, 0, 2]);
  assert.deepEqual(seenLast(steps), [1, 3, 0, 2]);
});

test("also after his own order: that order holds within unseen and within seen", () => {
  const steps = [seen(mk("A", "library", 1)), mk("B", "library", 2), seen(mk("C", "library", 3)), mk("D", "library", 4)];
  assert.equal(titles(partitionSteps(steps, ["tmdb:3", "tmdb:4", "tmdb:1", "tmdb:2"]).playable), "DBCA");
});

test("films not in the library: seen ones last too; a skipped film is not a seen one", () => {
  const steps = [seen(mk("A", "missing", 1)), mk("B", "gettable", 2), { ...mk("C", "library", 3), skipped: true }, mk("D", "library", 4)];
  const { playable, unavailable } = partitionSteps(steps, null);
  assert.equal(titles(unavailable), "BA");
  assert.equal(titles(playable), "CD");
});

test("a film can't be moved across the line between unseen and seen, nor past the ends", () => {
  const { playable } = partitionSteps([mk("A", "library", 1), mk("B", "library", 2), seen(mk("C", "library", 3)), seen(mk("D", "library", 4))], null);
  assert.deepEqual(playable.map((_, i) => canMove(playable, i, 1)), [true, false, true, false]);
  assert.deepEqual(playable.map((_, i) => canMove(playable, i, -1)), [false, true, false, true]);
  assert.equal(canMove(playable, -1, 1), false);
});
