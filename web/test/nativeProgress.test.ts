import { test } from "node:test";
import assert from "node:assert/strict";
import { newResumeGuard, resumeGuardStep } from "../src/lib/nativeProgress.ts";

const run = (resumeMs: number, positions: number[]) => {
  let g = newResumeGuard(resumeMs);
  return positions.map((p) => {
    const r = resumeGuardStep(g, p);
    g = r.guard;
    return r.save;
  });
};

test("no resume position: everything saves", () => {
  assert.deepEqual(run(0, [6000, 36000]), [true, true]);
});

test("a from-zero start never saves below the resume point", () => {
  assert.deepEqual(run(432000, [8000, 30000, 60000]), [false, false, false]);
});

test("a start that lands at the resume point saves from then on, including a later rewind", () => {
  assert.deepEqual(run(432000, [432500, 462000, 300000]), [true, true, true]);
});

test("slack: a report 5 s short of the resume point counts as reached", () => {
  assert.deepEqual(run(432000, [426999, 427000]), [false, true]);
});

test("resume shorter than the slack never blocks", () => {
  assert.deepEqual(run(3000, [100]), [true]);
});

test("the guard step is pure", () => {
  const g = newResumeGuard(100000);
  resumeGuardStep(g, 500000);
  assert.equal(g.reached, false);
});
