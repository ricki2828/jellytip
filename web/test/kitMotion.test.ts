// jtkit motion: tokens match the app's, and reduced motion leaves only a 120 ms opacity change.
import { afterEach, test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { JT_DURATIONS, JT_EASINGS, JT_RADII, jtAnimate, jtTrim, reducedFrames } from "../src/kit/motion.ts";

const g = globalThis as { matchMedia?: unknown };
const before = g.matchMedia;
afterEach(() => {
  g.matchMedia = before;
});

const reduce = (on: boolean) => {
  g.matchMedia = (q: string) => ({ matches: on && q === "(prefers-reduced-motion: reduce)" });
};

function fake() {
  const calls: { frames: unknown; options: unknown }[] = [];
  const el = { animate: (frames: unknown, options: unknown) => (calls.push({ frames, options }), { id: calls.length }) };
  return { el: el as unknown as Element, calls };
}

const rise = [{ opacity: 0, transform: "translateY(4px)" }, { opacity: 0.4 }, { opacity: 1, transform: "none" }];

test("with motion on, the frames pass through untouched on the token's time and easing", () => {
  reduce(false);
  const { el, calls } = fake();
  assert.ok(jtAnimate(el, rise, "focus"));
  assert.ok(jtAnimate(el, rise, "press", "exit"));
  assert.deepEqual(calls[0], { frames: rise, options: { duration: 220, easing: JT_EASINGS.cinema } });
  assert.deepEqual(calls[1].options, { duration: 80, easing: "cubic-bezier(0.4, 0, 1, 1)" });
});

test("reduced motion: only the opacity change is left, at 120 ms whatever the token", () => {
  reduce(true);
  const { el, calls } = fake();
  assert.ok(jtAnimate(el, rise, "moment"));
  assert.deepEqual(calls, [
    { frames: [{ opacity: 0, offset: 0 }, { opacity: 1, offset: 1 }], options: { duration: 120, easing: "linear" } },
  ]);
});

test("reduced motion: movement with no opacity change does not play", () => {
  reduce(true);
  const { el, calls } = fake();
  assert.equal(jtAnimate(el, [{ transform: "scale(0.9)" }, { transform: "none" }], "press"), null);
  assert.equal(jtAnimate(el, jtTrim(0, 1), "focus"), null);
  assert.equal(jtAnimate(el, { opacity: [1, 0, 1] }, "focus"), null); // a blink ends where it began
  assert.deepEqual(calls, []);
});

test("reducedFrames keeps a half-open fade pointing the right way", () => {
  assert.deepEqual(reducedFrames([{ opacity: 0 }, { transform: "none" }]), [{ opacity: 0, offset: 0 }]);
  assert.deepEqual(reducedFrames([{ transform: "none" }, { opacity: 0 }]), [{ opacity: 0, offset: 1 }]);
  assert.deepEqual(reducedFrames([{ opacity: 0 }]), [{ opacity: 0, offset: 1 }]);
  assert.deepEqual(reducedFrames({ opacity: 0, transform: "none" }), [{ opacity: 0, offset: 1 }]);
  assert.deepEqual(reducedFrames({ opacity: [0, 0.5, 1] }), [{ opacity: 0, offset: 0 }, { opacity: 1, offset: 1 }]);
});

test("an element that cannot animate is left alone", () => {
  reduce(false);
  assert.equal(jtAnimate({} as Element, rise, "focus"), null);
});

test("the kit's tokens agree with styles/tokens.css", () => {
  const css = readFileSync(new URL("../src/styles/tokens.css", import.meta.url), "utf8");
  const value = (name: string) => css.match(new RegExp(`--${name}: ([^;]+);`))?.[1];
  for (const k of ["micro", "focus", "sheet", "crossfade"] as const) assert.equal(value(`dur-${k}`), `${JT_DURATIONS[k]}ms`, k);
  for (const k of ["cinema", "snappy"] as const) assert.equal(value(`ease-${k}`), JT_EASINGS[k], k);
  for (const k of ["sm", "md", "lg", "xl"] as const) assert.equal(value(`r-${k}`), `${JT_RADII[k]}px`, k);
});
