import { test } from "node:test";
import assert from "node:assert/strict";
import { makeCoalescer, newResumeGuard, resumeGuardStep, type Timers } from "../src/lib/nativeProgress.ts";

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

test("resume beyond the real length: reaching the end releases the guard", () => {
  let g = newResumeGuard(900000);
  assert.equal(resumeGuardStep(g, 200000, 600000).save, false);
  const r = resumeGuardStep(g, 596000, 600000);
  assert.equal(r.save, true);
  assert.equal(r.guard.reached, true);
});

test("an ended save always passes", () => {
  assert.equal(resumeGuardStep(newResumeGuard(900000), 10000, 600000, true).save, true);
});

test("unknown duration keeps the guard", () => {
  assert.equal(resumeGuardStep(newResumeGuard(900000), 10000, 0).save, false);
});

test("the guard step is pure", () => {
  const g = newResumeGuard(100000);
  resumeGuardStep(g, 500000);
  assert.equal(g.reached, false);
});

const fake = () => {
  const q: { fn: () => void; h: number }[] = [];
  let n = 0;
  const timers: Timers = { set: (fn) => (q.push({ fn, h: ++n }), n), clear: (h) => void q.splice(q.findIndex((x) => x.h === h), 1) };
  return { timers, fire: () => q.splice(0).forEach((x) => x.fn()), size: () => q.length };
};

test("a burst collapses to the latest value", () => {
  const t = fake();
  const out: number[] = [];
  const c = makeCoalescer<number>((v) => out.push(v), 300, t.timers);
  [30, 60, 90, 120].forEach((v) => c.push(v));
  assert.equal(t.size(), 1);
  t.fire();
  assert.deepEqual(out, [120]);
  c.push(150);
  t.fire();
  assert.deepEqual(out, [120, 150]);
});

test("cancel drops the waiting value; flush sends it now", () => {
  const t = fake();
  const out: number[] = [];
  const c = makeCoalescer<number>((v) => out.push(v), 300, t.timers);
  c.push(1);
  c.cancel();
  t.fire();
  assert.deepEqual(out, []);
  c.push(2);
  c.flush();
  t.fire();
  assert.deepEqual(out, [2]);
});
