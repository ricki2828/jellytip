// jtkit dip motion (provisional direction): the plan for each change, what it does to the svg, interruptions, the press.
// There is no DOM here, so the svg is a stand-in that records styles and animations.
import { afterEach, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { JT_DIP } from "../src/kit/dip.gen.ts";
import { createDip, dipForm, planDip, type DipChange } from "../src/kit/dip.ts";
import { jtPress } from "../src/kit/press.ts";
import { JT_EASINGS } from "../src/kit/motion.ts";
import { loadKit } from "./fixtures/loadKit.ts";

const g = globalThis as Record<string, any>;
const NAMES = ["matchMedia", "getComputedStyle", "DOMMatrixReadOnly"];
const saved = NAMES.map((k) => g[k]);
let reduced = false;

beforeEach(() => {
  reduced = false;
  g.matchMedia = () => ({ matches: reduced });
  g.getComputedStyle = (el: Fake) => ({ transform: el.now, scale: el.now });
  g.DOMMatrixReadOnly = class {
    m42: number;
    constructor(t: string) {
      this.m42 = Number(t);
    }
  };
});
afterEach(() => NAMES.forEach((k, i) => (g[k] = saved[i])));

class Fake {
  style: Record<string, string> = {};
  /** What getComputedStyle reports mid-move. */
  now = "0";
  plays: { frames: any[]; options: any; cancelled: boolean; onfinish: (() => void) | null; playState: string; cancel(): void }[] = [];
  animate(frames: any[], options: any) {
    const play = { frames, options, cancelled: false, onfinish: null, playState: "running", cancel: () => void (play.cancelled = true) };
    this.plays.push(play);
    return play;
  }
}

function icon() {
  const parts = { coat: new Fake(), rest: new Fake(), layer: new Fake(), wave: new Fake() };
  const by: Record<string, Fake> = { ".jt-p-coat": parts.coat, ".jt-p-coatrest": parts.rest, ".jt-dip": parts.layer, ".jt-dip-wave": parts.wave };
  return { ...parts, svg: { querySelector: (s: string) => by[s] ?? null } as unknown as Element };
}

const heart = dipForm("heart", false)!; // rest 15.6, dip 8.4
const turn = (on: boolean, more: Partial<DipChange> = {}): DipChange => ({ iconChanged: false, on, offAtOnce: false, ...more });
const styles = (i: ReturnType<typeof icon>) => [i.coat, i.rest, i.layer, i.wave].map((n) => Object.values(n.style).join(""));

test("the plan for every change", () => {
  const near = (move: any) => ({ ...move, over: Math.round(move.over * 1000) / 1000 });
  const wave = (from: number, over: number, end: number, ms: number) => ({ kind: "wave", from, over, end, ms });
  assert.deepEqual(near(planDip(heart, turn(true), 15.6, false)), wave(15.6, 7.8, 8.4, 240));
  assert.deepEqual(near(planDip(heart, turn(false), 8.4, false)), wave(8.4, 16.2, 15.6, 240));
  assert.deepEqual(near(planDip(heart, turn(true, { iconChanged: true }), 15.6, false)), wave(25, 7.8, 8.4, 260));
  assert.deepEqual(near(planDip(heart, turn(false, { iconChanged: true }), 8.4, false)), wave(25, 15, 15.6, 200));
  assert.deepEqual(planDip(heart, turn(false, { offAtOnce: true }), 8.4, false), { kind: "none" });
  assert.equal(planDip(heart, turn(true, { offAtOnce: true }), 15.6, false).kind, "wave");
});

test("reduced motion: only turning on fades; everything else is an instant swap", () => {
  assert.deepEqual(planDip(heart, turn(true), 15.6, true), { kind: "fade" });
  for (const c of [turn(false), turn(true, { iconChanged: true }), turn(false, { iconChanged: true })]) assert.deepEqual(planDip(heart, c, 9, true), { kind: "none" });
});

test("a dip moves only the wave, hides both static coats meanwhile, and leaves nothing behind", () => {
  const i = icon();
  createDip().change(i.svg, heart, turn(true), { form: heart, on: false });
  const [play] = i.wave.plays;
  assert.deepEqual(play.options, { duration: 240, easing: "linear" });
  assert.deepEqual(play.frames.map((f) => [f.offset, f.easing]), [[undefined, JT_EASINGS.cinema], [JT_DIP.split, JT_DIP.setEasing], [undefined, undefined]]);
  assert.equal(play.frames[0].transform, "translate(0px, 15.6px)");
  assert.equal(play.frames[2].transform, "translate(0px, 8.4px)");
  assert.deepEqual(styles(i), ["0", "0", "inline", "translate(0px, 8.4px)"]);
  assert.equal(i.coat.plays.length + i.rest.plays.length + i.layer.plays.length, 0);
  play.onfinish!();
  assert.deepEqual(styles(i), ["", "", "", ""]);
});

test("an interruption drops the running move and starts from where the wave is", () => {
  const i = icon();
  const dip = createDip();
  dip.change(i.svg, heart, turn(true), { form: heart, on: false });
  i.wave.now = "11.3";
  dip.change(i.svg, heart, turn(false), { form: heart, on: true });
  assert.equal(i.wave.plays.length, 2);
  assert.ok(i.wave.plays[0].cancelled);
  assert.equal(i.wave.plays[0].onfinish, null, "the dropped move cannot tidy up the new one");
  assert.equal(i.wave.plays[1].frames[0].transform, "translate(0px, 11.3px)");
  dip.change(i.svg, heart, turn(false, { offAtOnce: true }), { form: heart, on: false });
  assert.deepEqual(styles(i), ["", "", "", ""], "an instant swap clears a move in flight");
});

test("reduced motion fades the coat in over the resting one, which stays until the end", () => {
  reduced = true;
  const i = icon();
  createDip().change(i.svg, heart, turn(true), { form: heart, on: false });
  assert.equal(i.wave.plays.length, 0);
  assert.deepEqual(i.coat.plays[0].options, { duration: 120, easing: "linear" });
  assert.deepEqual(styles(i), ["", "1", "", ""]);
  i.coat.plays[0].onfinish!();
  assert.deepEqual(styles(i), ["", "", "", ""]);
});

test("press: 240 ms through 0.96 and 1.02, restarts from the current size, still under reduced motion", () => {
  const el = new Fake();
  jtPress(el as unknown as Element);
  assert.deepEqual(el.plays[0].options, { duration: 240, easing: "linear" });
  assert.deepEqual(el.plays[0].frames, [
    { offset: 0, scale: "1" },
    { offset: 0.3, scale: "0.96" },
    { offset: 0.7, scale: "1.02" },
    { offset: 1, scale: "1" },
  ]);
  el.now = "0.97";
  jtPress(el as unknown as Element);
  assert.ok(el.plays[0].cancelled);
  assert.equal(el.plays[1].frames[0].scale, "0.97");
  reduced = true;
  assert.equal(jtPress(el as unknown as Element), null);
});

test("JtDipIcon at rest is JtIcon plus a hidden, clipped wave; each instance has its own clip id", async () => {
  const { JtDipIcon } = await loadKit("JtDipIcon.tsx");
  const html = renderToStaticMarkup(
    createElement("div", null, ...[true, false].map((on) => createElement(JtDipIcon, { key: String(on), name: "watch", on })), createElement(JtDipIcon, { name: "watch", on: true, size: 16 })),
  );
  const ids = [...html.matchAll(/<clipPath id="([\w-]+)"/g)].map((m) => m[1]);
  assert.equal(ids.length, 3);
  assert.equal(new Set(ids).size, 3);
  assert.deepEqual([...html.matchAll(/class="jt-dip" display="none" clip-path="url\(#([\w-]+)\)"/g)].map((m) => m[1]), ids);
  assert.deepEqual([...html.matchAll(/class="jt-dip-wave"[^>]*fill="([^"]+)"/g)].map((m) => m[1]), ["var(--accent-jelly)", "currentColor", "var(--accent-jelly)"]);
  assert.ok(html.includes(dipForm("watch", true)!.d) && dipForm("watch", true) !== dipForm("watch", false));
  assert.ok(html.includes(JT_DIP.waveSmall));
  assert.doesNotMatch(html, /style=/);
  const spot = renderToStaticMarkup(createElement(JtDipIcon, { name: "spot", on: false }));
  assert.doesNotMatch(spot, /clipPath|jt-dip/, "a drawing with no form has nothing to move");
});
