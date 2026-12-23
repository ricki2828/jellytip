// jtkit dip motion: the plan for each change, what it does to the svg, interruptions, the press.
// There is no DOM here, so the svg is a stand-in that records styles and animations.
import { afterEach, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { JT_DIP, JT_DIP_FORMS } from "../src/kit/dip.gen.ts";
import { createDip, dipForm, planDip, planSurge, planTick, waveLength, type DipChange, type DipMove } from "../src/kit/dip.ts";
import { jtBadgeDip, jtFocusFill, jtPress } from "../src/kit/press.ts";
import { JT_EASINGS } from "../src/kit/motion.ts";
import { loadKit } from "./fixtures/loadKit.ts";

const g = globalThis as Record<string, any>;
const NAMES = ["matchMedia", "getComputedStyle", "DOMMatrixReadOnly"];
const saved = NAMES.map((k) => g[k]);
let reduced = false;

beforeEach(() => {
  reduced = false;
  g.matchMedia = () => ({ matches: reduced });
  g.getComputedStyle = (el: Fake) => ({ transform: el.now, scale: el.now, translate: el.now });
  g.DOMMatrixReadOnly = class {
    m41: number;
    m42: number;
    constructor(t: string) {
      [this.m42, this.m41 = 0] = t.split(" ").map(Number);
    }
  };
});
afterEach(() => NAMES.forEach((k, i) => (g[k] = saved[i])));

class Fake {
  style: Record<string, string> = {};
  /** What getComputedStyle reports mid-move: for the wave, its height and then its shift. */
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

/** A wave move as [time, height, shift] rows, rounded. */
const rows = (move: DipMove) => {
  assert.equal(move.kind, "wave");
  return (move as Extract<DipMove, { kind: "wave" }>).keys.map((k) => [k.at, k.y, k.x].map((v) => Math.round(v * 1000) / 1000));
};
const at = (y: number, x = 0) => ({ y, x });
const dipPlan = (change: DipChange, now: { y: number; x: number }, length = 5) => planDip(heart, change, now, false, length);

test("the plan for every change", () => {
  const check = (move: DipMove, from: number, over: number, end: number, ms: number, dipped: boolean) => {
    assert.deepEqual(rows(move), [[0, from, 0], [0.72, over, 0], [1, end, 0]]);
    assert.deepEqual([(move as any).ms, (move as any).dipped], [ms, dipped]);
  };
  check(dipPlan(turn(true), at(15.6)), 15.6, 7.8, 8.4, 240, true);
  check(dipPlan(turn(false), at(8.4)), 8.4, 16.2, 15.6, 240, false);
  check(dipPlan(turn(true, { iconChanged: true }), at(15.6)), 25, 7.8, 8.4, 260, true);
  check(dipPlan(turn(false, { iconChanged: true }), at(8.4)), 25, 15, 15.6, 200, false);
  check(dipPlan(turn(true, { turnOn: "get" }), at(15.6)), 15.6, 7.8, 8.4, 340, true);
  assert.deepEqual(dipPlan(turn(false, { offAtOnce: true }), at(8.4)), { kind: "none" });
  assert.equal(dipPlan(turn(true, { offAtOnce: true }), at(15.6)).kind, "wave");
});

test("listening: up, then one whole wave goes by, whichever wave the drawing has", () => {
  const listen = turn(true, { turnOn: "listen" });
  assert.deepEqual(rows(dipPlan(listen, at(15.6))), [[0, 15.6, 0], [0.28, 8.4, 1.4], [0.8, 8.4, 4], [1, 8.4, 5]]);
  assert.equal((dipPlan(listen, at(15.6)) as any).ms, 900);
  assert.deepEqual(rows(dipPlan(listen, at(15.6), waveLength(true))).at(-1), [1, 8.4, 7.2]);
});

test("a wave caught part way across finishes its length, and never runs backwards", () => {
  assert.deepEqual(rows(dipPlan(turn(false), at(8.4, 3))), [[0, 8.4, 3], [0.72, 16.2, 5], [1, 15.6, 5]]);
  assert.deepEqual(rows(planTick(heart, false, at(12, 3), false, 5)).at(-1), [1, 15.6, 5]);
  assert.deepEqual(rows(planSurge(heart, true, at(8, 3), false, 5)).at(-1), [1, 8.4, 5]);
  const xs = rows(dipPlan(turn(true, { turnOn: "listen" }), at(9, 4.5))).map((r) => r[2]);
  assert.deepEqual(xs, [...xs].sort((a, b) => a - b));
});

test("focus: the coat comes up to where it belongs, or goes on from where it is", () => {
  assert.deepEqual(rows(planSurge(heart, false, null, false, 5)), [[0, 25, 0], [0.72, 15, 0], [1, 15.6, 0]]);
  assert.deepEqual(rows(planSurge(heart, true, null, false, 5)), [[0, 13.4, 0], [0.72, 7.8, 0], [1, 8.4, 0]]);
  assert.deepEqual(rows(planSurge(heart, false, at(19), false, 5))[0], [0, 19, 0]);
  assert.deepEqual(rows(planSurge(heart, false, at(9), false, 5))[1], [0.72, 16.2, 0], "from above, it passes its line downwards");
  assert.equal((planSurge(heart, true, null, false, 5) as any).ms, 200);
  assert.deepEqual(planSurge(heart, true, null, true, 5), { kind: "none" });
});

test("tick: up and back in the accent; reduced motion only shows the dipped coat for 200 ms", () => {
  const tick = planTick(heart, false, at(15.6), false, 5) as any;
  assert.deepEqual(rows(tick), [[0, 15.6, 0], [0.5, 8.4, 0], [1, 15.6, 0]]);
  assert.deepEqual([tick.ms, tick.dipped], [400, true]);
  assert.deepEqual(planTick(heart, false, at(15.6), true, 5), { kind: "hold", ms: 200 });
});

test("every move of every icon ends on its drawing", () => {
  for (const [name, form] of Object.entries(JT_DIP_FORMS)) {
    const length = waveLength(name.endsWith(".sm"));
    for (const on of [true, false]) {
      const end = on ? form.dip : form.rest;
      const moves = (["dip", "get", "listen"] as const).map((turnOn) => planDip(form, turn(on, { turnOn }), at(12, 2), false, length));
      moves.push(planDip(form, turn(on, { iconChanged: true }), at(12, 2), false, length), planSurge(form, on, null, false, length), planTick(form, on, at(12), false, length));
      for (const move of moves) {
        const last = (move as any).keys.at(-1);
        assert.equal(last.y, end, name);
        assert.equal(last.x % length, 0, name);
      }
    }
  }
});

test("reduced motion: only turning on fades; everything else is an instant swap", () => {
  assert.deepEqual(planDip(heart, turn(true), at(15.6), true, 5), { kind: "fade" });
  for (const c of [turn(false), turn(true, { iconChanged: true }), turn(false, { iconChanged: true })]) assert.deepEqual(planDip(heart, c, at(9), true, 5), { kind: "none" });
});

test("a dip moves only the wave, hides both static coats meanwhile, and leaves nothing behind", () => {
  const i = icon();
  createDip().change(i.svg, heart, turn(true), { form: heart, on: false });
  const [play] = i.wave.plays;
  assert.deepEqual(play.options, { duration: 240, easing: "linear" });
  assert.deepEqual(play.frames.map((f) => [f.offset, f.easing]), [[0, JT_EASINGS.cinema], [JT_DIP.split, JT_DIP.setEasing], [1, "linear"]]);
  assert.equal(play.frames[0].transform, "translate(0px, 15.6px)");
  assert.equal(play.frames[2].transform, "translate(0px, 8.4px)");
  assert.deepEqual(styles(i), ["0", "0", "inline", "translate(0px, 8.4px)var(--accent-jelly)"]);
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

test("a tick shows in the accent while the icon stays off, and a second starts from where the wave is", () => {
  const i = icon();
  const dip = createDip();
  dip.tick(i.svg, heart, false);
  assert.equal(i.wave.style.fill, "var(--accent-jelly)");
  i.wave.now = "10.2 1.5";
  dip.tick(i.svg, heart, false);
  assert.ok(i.wave.plays[0].cancelled);
  assert.equal(i.wave.plays[1].frames[0].transform, "translate(1.5px, 10.2px)");
  i.wave.plays[1].onfinish!();
  assert.deepEqual(styles(i), ["", "", "", ""]);
});

test("reduced tick: the dipped coat for 200 ms, then nothing left", () => {
  reduced = true;
  const i = icon();
  createDip().tick(i.svg, heart, false);
  assert.equal(i.wave.plays.length, 0);
  assert.equal(i.coat.plays[0].options.duration, 200);
  assert.deepEqual(styles(i), ["1var(--accent-jelly)", "0", "", ""]);
  i.coat.plays[0].onfinish!();
  assert.deepEqual(styles(i), ["", "", "", ""]);
});

test("reduced focus leaves a fade that is running alone", () => {
  reduced = true;
  const i = icon();
  const dip = createDip();
  dip.change(i.svg, heart, turn(true), { form: heart, on: false });
  dip.surge(i.svg, heart, true);
  assert.equal(i.coat.plays[0].cancelled, false);
});

test("badge: 340 ms down 6 and back, restarts from where it is, still under reduced motion", () => {
  const el = new Fake();
  jtBadgeDip(el as unknown as Element);
  assert.equal(el.plays[0].options.duration, 340);
  assert.deepEqual(el.plays[0].frames.map((f) => [f.offset, f.translate]), [[0, "0px 0px"], [0.4, "0px 6px"], [0.8, "0px -1px"], [1, "0px 0px"]]);
  el.now = "0px 4px";
  jtBadgeDip(el as unknown as Element);
  assert.ok(el.plays[0].cancelled);
  assert.equal(el.plays[1].frames[0].translate, "0px 4px");
  reduced = true;
  assert.equal(jtBadgeDip(el as unknown as Element), null);
});

test("row fill: 180 ms, eased over the whole time, still under reduced motion", () => {
  const el = new Fake();
  jtFocusFill(el as unknown as Element);
  assert.deepEqual(el.plays[0].options, { duration: 180, easing: JT_EASINGS.cinema });
  assert.deepEqual(el.plays[0].frames, [{ offset: 0, scale: "0.97 0.9" }, { offset: 0.6, scale: "1.01 1.03" }, { offset: 1, scale: "1 1" }]);
  reduced = true;
  assert.equal(jtFocusFill(el as unknown as Element), null);
});

test("JtSpot at rest is the drawing plus a hidden, clipped slab", async () => {
  const { JtSpot } = await loadKit("JtSpot.tsx");
  const html = renderToStaticMarkup(createElement(JtSpot));
  assert.match(html, /<g class="jt-spot" display="none" clip-path="url\(#[\w-]+\)">/);
  assert.match(html, /viewBox="0 0 200 120"/);
  assert.doesNotMatch(html, /style=/);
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
