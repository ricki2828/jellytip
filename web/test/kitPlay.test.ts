// jtkit Play moment: the sheet's shape, and the promise that the swap happens exactly once and the sheet goes away.
// There is no DOM here: elements are stand-ins whose animations end when the test says so.
import { afterEach, beforeEach, mock, test } from "node:test";
import assert from "node:assert/strict";
import { createPlayMoment, playShape, riseMs } from "../src/kit/play.ts";

const g = globalThis as Record<string, any>;
const NAMES = ["document", "matchMedia", "getComputedStyle", "DOMMatrixReadOnly", "requestAnimationFrame", "cancelAnimationFrame", "ResizeObserver"];
const saved = NAMES.map((k) => g[k]);
let reduced = false;
let resized: (() => void)[] = [];

class Fake {
  style: Record<string, string> = {};
  children: Fake[] = [];
  parent: Fake | null = null;
  classes = new Set<string>();
  className = "";
  offset = 0;
  classList = { add: (c: string) => this.classes.add(c), remove: (c: string) => this.classes.delete(c) };
  plays: any[] = [];
  box = { left: 0, top: 0, width: 960, height: 540 };
  attributes: Record<string, string> = {};
  get firstElementChild() {
    return this.children[0];
  }
  setAttribute(k: string, v: string) {
    this.attributes[k] = v;
  }
  append(...all: Fake[]) {
    for (const c of all) c.parent = this;
    this.children.push(...all);
  }
  remove() {
    if (this.parent) this.parent.children = this.parent.children.filter((c) => c !== this);
    this.parent = null;
  }
  getBoundingClientRect() {
    return this.box;
  }
  animate(frames: any[], options: any) {
    const play: any = { frames, options, currentTime: null as null | number, effect: { setKeyframes: (f: any[]) => void (play.frames = f) }, cancelled: false, onfinish: null as null | (() => void), cancel: () => void (play.cancelled = true) };
    this.plays.push(play);
    return play;
  }
}

beforeEach(() => {
  reduced = false;
  mock.timers.enable({ apis: ["setTimeout"] });
  g.document = { createElement: () => new Fake(), createElementNS: () => new Fake() };
  g.matchMedia = () => ({ matches: reduced });
  g.getComputedStyle = (el: Fake) => ({ transform: el.offset });
  g.DOMMatrixReadOnly = class {
    m42: number;
    constructor(offset: number) {
      this.m42 = offset;
    }
  };
  g.requestAnimationFrame = () => 1;
  g.cancelAnimationFrame = () => {};
  resized = [];
  g.ResizeObserver = class {
    fire: () => void;
    constructor(fire: () => void) {
      this.fire = fire;
    }
    observe() {
      resized.push(this.fire);
    }
    disconnect() {
      resized = resized.filter((f) => f !== this.fire);
    }
  };
});
afterEach(() => {
  mock.timers.reset();
  NAMES.forEach((k, i) => (g[k] = saved[i]));
});

function stage(options?: { plainCut?: boolean }) {
  const host = new Fake();
  const icon = new Fake();
  icon.box = { left: 60, top: 400, width: 24, height: 24 };
  const moment = createPlayMoment(host as unknown as HTMLElement, options);
  const s = {
    host,
    icon,
    moment,
    swaps: 0,
    press: () => moment.play(icon as unknown as Element, () => void s.swaps++),
    all: () => host.children[0].children[0],
    sheet: () => s.all().children[0],
    mark: () => s.all().children[1],
  };
  return s;
}

test("the sheet covers the whole surface, and both its rests are outside it", () => {
  for (const [w, h] of [[960, 540], [390, 844], [1920, 1080]]) {
    const s = playShape(w, h);
    assert.ok(Math.abs(s.rise - w / 3.5 / 8) < 1e-9, "an eighth of its length");
    assert.ok(s.below >= h);
    assert.ok(s.cover + 2 * s.rise <= 1e-9, "the lowest point of its top edge is above the surface");
    assert.ok(s.cover + s.height - 2 * s.rise >= h - 1e-9, "the highest point of its bottom edge is below it");
    assert.ok(s.gone + s.height <= 0);
    assert.equal(s.d.match(/C/g)!.length, 14);
    assert.ok(s.d.includes(` ${w} ${2 * s.rise}V${s.height}`), "the edges meet at the right-hand side");
    assert.equal(riseMs(s, s.below), 520);
  }
});

test("rise, swap behind full cover, hold, leave, nothing left", () => {
  const s = stage();
  assert.equal(s.press(), true);
  assert.equal(s.moment.running, true);
  assert.equal(s.icon.style.opacity, "0");
  const [rise] = s.sheet().plays;
  assert.deepEqual(rise.frames.map((f: any) => f.transform), ["translateY(542px)", `translateY(${playShape(960, 540).cover}px)`]);
  assert.equal(rise.options.duration, 520);
  assert.deepEqual([s.mark().plays[0].options.delay, s.mark().plays[0].options.duration], [130, 440]);
  assert.match(s.mark().plays[0].frames[0].transform, /^translate\(24px, 364px\) scale\(0.25\)$/);
  assert.equal(s.swaps, 0);
  rise.onfinish();
  assert.equal(s.swaps, 1);
  assert.equal(s.all().plays.length, 0, "it holds first");
  mock.timers.tick(90);
  const [leave] = s.all().plays;
  assert.equal(leave.options.duration, 480);
  leave.onfinish();
  assert.deepEqual([s.host.children.length, s.moment.running, s.icon.style.opacity, s.swaps], [0, false, "", 1]);
  mock.timers.tick(5000);
  assert.equal(s.swaps, 1);
});

test("cancelled on the way up: it swaps at once and is gone; later: it does not swap again", () => {
  const up = stage();
  up.press();
  const [rise] = up.sheet().plays;
  up.moment.cancel();
  assert.ok(rise.cancelled);
  assert.deepEqual([up.swaps, up.host.children.length, up.moment.running], [1, 0, false]);
  mock.timers.tick(5000);
  up.moment.cancel();
  assert.equal(up.swaps, 1);

  const out = stage();
  out.press();
  out.sheet().plays[0].onfinish();
  out.moment.cancel();
  mock.timers.tick(5000);
  assert.deepEqual([out.swaps, out.host.children.length], [1, 0]);
});

test("a second press on the way up is refused and nothing queues", () => {
  const s = stage();
  s.press();
  assert.equal(s.press(), false);
  s.sheet().plays[0].onfinish();
  mock.timers.tick(90);
  s.all().plays[0].onfinish();
  assert.deepEqual([s.swaps, s.host.children.length], [1, 0]);
});

test("the phone turns while the sheet leaves: it follows the new size to its end", () => {
  const s = stage();
  s.press();
  s.sheet().plays[0].onfinish();
  mock.timers.tick(90);
  const [leave] = s.all().plays;
  s.host.box = { left: 0, top: 0, width: 540, height: 960 };
  resized.forEach((f) => f());
  const shape = playShape(540, 960);
  assert.equal(s.sheet().attributes.width, "540");
  assert.equal(leave.frames[1].transform, `translateY(${shape.gone - shape.cover}px)`);
  leave.onfinish();
  assert.equal(s.host.children.length, 0);
  assert.equal(s.swaps, 1);
});

test("a WebView without ResizeObserver still plays once and clears", () => {
  g.ResizeObserver = undefined;
  const s = stage();
  assert.equal(s.press(), true);
  s.sheet().plays[0].onfinish();
  mock.timers.tick(90);
  s.all().plays[0].onfinish();
  assert.equal(s.host.children.length, 0);
  assert.equal(s.swaps, 1);
});

test("a press while the sheet leaves takes over from where it is", () => {
  const s = stage();
  s.press();
  s.sheet().plays[0].onfinish();
  mock.timers.tick(90);
  const first = s.all();
  first.offset = -200;
  assert.equal(s.press(), true);
  assert.ok(first.plays[0].cancelled);
  assert.equal(s.host.children.length, 1);
  const [back] = s.all().plays;
  assert.deepEqual(back.frames.map((f: any) => f.transform), ["translateY(-200px)", "translateY(0px)"]);
  assert.ok(back.options.duration < 520);
  assert.equal(s.swaps, 1);
  back.onfinish();
  mock.timers.tick(90);
  s.all().plays[1].onfinish();
  assert.deepEqual([s.swaps, s.host.children.length, s.moment.running], [2, 0, false]);
});

test("plain cut, reduced motion and a host with no size: the swap at once, nothing drawn", () => {
  const cut = stage({ plainCut: true });
  assert.equal(cut.press(), true);
  const flat = stage();
  flat.host.box = { left: 0, top: 0, width: 0, height: 0 };
  flat.press();
  reduced = true;
  const still = stage();
  still.press();
  for (const s of [cut, flat, still]) assert.deepEqual([s.swaps, s.host.children.length, s.moment.running], [1, 0, false]);
});

test("a swap that throws still lets the sheet go", () => {
  const s = stage();
  let calls = 0;
  s.moment.play(null, () => {
    calls++;
    throw new Error("no player");
  });
  assert.throws(() => s.sheet().plays[0].onfinish(), /no player/);
  mock.timers.tick(90);
  s.all().plays[0].onfinish();
  assert.deepEqual([calls, s.host.children.length, s.moment.running], [1, 0, false]);
});

test("if the page is not being drawn and no animation ever ends, it still swaps once and goes", () => {
  const s = stage();
  s.press();
  mock.timers.tick(520 + 400);
  assert.equal(s.swaps, 1);
  mock.timers.tick(90);
  mock.timers.tick(480 + 400);
  assert.deepEqual([s.swaps, s.host.children.length, s.moment.running], [1, 0, false]);
});

const wide = { left: 0, top: 0, width: 1200, height: 600 };
const fits = (s: ReturnType<typeof stage>) => {
  const shape = playShape(1200, 600);
  assert.deepEqual(
    [s.sheet().attributes.width, s.sheet().attributes.height, s.sheet().children[0].attributes.d, s.sheet().style.transform, s.mark().style.transform],
    ["1200", String(shape.height), shape.d, `translateY(${shape.cover}px)`, "translate(552px, 252px)"],
  );
};

test("the surface changes size on the way up: the sheet follows and covers the new size at the swap", () => {
  const s = stage();
  s.press();
  s.host.box = wide;
  resized.forEach((f) => f());
  fits(s);
  const shape = playShape(1200, 600);
  assert.deepEqual(s.sheet().plays[0].frames.map((f: any) => f.transform), ["translateY(602px)", `translateY(${shape.cover}px)`]);
  assert.equal(s.mark().plays[0].frames[2].transform, "translate(552px, 252px) scale(1)");
  assert.deepEqual([s.sheet().plays.length, s.swaps], [1, 0], "the same rise goes on");
  s.sheet().plays[0].onfinish();
  mock.timers.tick(90);
  assert.equal(s.all().plays[0].frames[1].transform, `translateY(${shape.gone - shape.cover}px)`);
  s.all().plays[0].onfinish();
  assert.deepEqual([s.swaps, s.host.children.length, resized.length], [1, 0, 0]);
});

test("a new size in the very frame the rise ends is covered before the swap", () => {
  const s = stage();
  s.moment.play(null, () => fits(s));
  s.host.box = wide;
  s.sheet().plays[0].onfinish();
  fits(s);
});

test("a busy page starts the rise late: the timer waits for it and does not swap half way", () => {
  const s = stage();
  s.press();
  const [rise] = s.sheet().plays;
  rise.currentTime = 200;
  mock.timers.tick(520 + 400);
  assert.deepEqual([s.swaps, rise.cancelled], [0, false]);
  mock.timers.tick(320);
  rise.onfinish();
  assert.equal(s.swaps, 1);
  mock.timers.tick(5000);
  assert.equal(s.swaps, 1);
});

test("a rise that stops half way jumps to full cover and only then swaps", () => {
  const s = stage();
  let atSwap: boolean[] = [];
  s.moment.play(s.icon as unknown as Element, () => {
    atSwap = [s.sheet().plays[0].cancelled, s.mark().plays[0].cancelled];
    s.swaps++;
  });
  s.sheet().plays[0].currentTime = 200;
  mock.timers.tick(920);
  assert.equal(s.swaps, 0);
  mock.timers.tick(720);
  assert.deepEqual([s.swaps, ...atSwap], [1, true, true]);
  assert.equal(s.sheet().style.transform, `translateY(${playShape(960, 540).cover}px)`);
});
